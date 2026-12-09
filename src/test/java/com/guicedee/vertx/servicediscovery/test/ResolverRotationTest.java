package com.guicedee.vertx.servicediscovery.test;

import com.google.inject.Key;
import com.google.inject.TypeLiteral;
import com.google.inject.name.Names;
import com.guicedee.client.IGuiceContext;
import com.guicedee.client.services.IGuiceDiscovery;
import com.guicedee.vertx.servicediscovery.IServiceResolverProvider;
import com.guicedee.vertx.servicediscovery.ServiceResolverOptions;
import com.guicedee.vertx.servicediscovery.ServiceResolverRegistry;
import com.guicedee.vertx.servicediscovery.implementations.ServiceResolverPreStartup;
import io.vertx.core.net.AddressResolver;
import io.vertx.core.net.SocketAddress;
import io.vertx.serviceresolver.ServiceAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Credential and endpoint rotation through the resolver cache across destroy and re-init. A recording provider
 * stands in for a real backend, so no network peer is contacted and only fake credentials are used. It shows what
 * each generation's resolver factory was handed, that A's resolvers are not reused or left bound in B, and that a
 * resolver the caller put in the registry is never replaced or evicted.
 */
public class ResolverRotationTest {
    @Test
    void rotatesCredentialsAndEndpointsWithoutStaleResolvers(@TempDir Path work) throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        String modulePath = System.getProperty("jdk.module.path")
                + File.pathSeparator
                + Path.of(getClass()
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI());
        Path output = work.resolve("rotation.log");
        Process child = new ProcessBuilder(
                        java.toString(),
                        "-DGUICEDEE_DISCOVERY_MODE=spi",
                        "--module-path",
                        modulePath,
                        "-m",
                        getClass().getModule().getName() + "/" + getClass().getName())
                .directory(work.toFile())
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS), "Resolver rotation fixture timed out");
            assertEquals(0, child.exitValue(), Files.readString(output));
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        var context = IGuiceContext.instance();
        AddressResolver<ServiceAddress> borrowed = AddressResolver.mappingResolver(
                ignored -> List.of(SocketAddress.inetSocketAddress(1234, "127.0.0.1")));
        ServiceResolverRegistry.getResolvers().put("rot-borrowed", borrowed);
        try {
            System.setProperty("guicedee.test.rotation", "a");
            System.setProperty("SERVICE_RESOLVER_ROT_CONSUL_TOKEN", "fake-token-a");
            System.setProperty("SERVICE_RESOLVER_ROT_KUBE_BEARER_TOKEN", "fake-kube-token-a");
            System.setProperty("SERVICE_RESOLVER_ROT_CONSUL_PORT", "18001");
            var injectorA = start(context);
            var seenA = Provider.created.get("rot");
            assertEquals(1, seenA.size());
            assertEquals("fake-token-a|fake-kube-token-a|18001", seenA.getFirst().credentialsAndPort());
            assertEquals(1, Provider.created.get("rot-a-only").size());
            assertNull(Provider.created.get("rot-borrowed"), "a caller-registered resolver is never replaced");
            assertSame(borrowed, ServiceResolverRegistry.getResolver("rot-borrowed"));
            var rotA = ServiceResolverRegistry.getResolver("rot");
            assertSame(seenA.getFirst().resolver(), rotA);
            assertSame(rotA, injectorA.getInstance(key("rot")));
            assertNotNull(injectorA.getExistingBinding(key("rot-a-only")));

            context.destroy();
            assertEquals(List.of("rot-borrowed"), List.copyOf(ServiceResolverRegistry.getResolvers().keySet()));
            assertSame(borrowed, ServiceResolverRegistry.getResolvers().get("rot-borrowed"));
            assertTrue(ServiceResolverPreStartup.getNamedResolverOptions().isEmpty());

            System.setProperty("guicedee.test.rotation", "b");
            System.setProperty("SERVICE_RESOLVER_ROT_CONSUL_TOKEN", "fake-token-b");
            System.setProperty("SERVICE_RESOLVER_ROT_KUBE_BEARER_TOKEN", "fake-kube-token-b");
            System.setProperty("SERVICE_RESOLVER_ROT_CONSUL_PORT", "18002");
            var injectorB = start(context);
            var seenB = Provider.created.get("rot");
            assertEquals(2, seenB.size());
            assertEquals("fake-token-b|fake-kube-token-b|18002", seenB.get(1).credentialsAndPort());
            assertNotSame(rotA, ServiceResolverRegistry.getResolver("rot"));
            assertSame(seenB.get(1).resolver(), injectorB.getInstance(key("rot")));
            assertEquals(1, Provider.created.get("rot-a-only").size(), "A-only resolver is not recreated for B");
            assertFalse(ServiceResolverRegistry.getResolvers().containsKey("rot-a-only"));
            assertNull(injectorB.getExistingBinding(key("rot-a-only")), "A-only binding must not survive into B");
            assertEquals(1, Provider.created.get("rot-b-only").size());
            assertNotNull(injectorB.getExistingBinding(key("rot-b-only")));
            assertNull(Provider.created.get("rot-borrowed"));
            assertSame(borrowed, ServiceResolverRegistry.getResolver("rot-borrowed"));

            context.destroy();
            assertEquals(List.of("rot-borrowed"), List.copyOf(ServiceResolverRegistry.getResolvers().keySet()));
        } finally {
            context.destroy();
            assertSame(borrowed, ServiceResolverRegistry.getResolvers().remove("rot-borrowed"));
        }
    }

    private static Key<AddressResolver<ServiceAddress>> key(String name) {
        return Key.get(new TypeLiteral<AddressResolver<ServiceAddress>>() {}, Names.named(name));
    }

    private static com.google.inject.Injector start(IGuiceContext context) throws Exception {
        IGuiceContext.registerModule(ResolverRotationTest.class);
        var injector = context.inject();
        context.getLoadingFinished().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
        return injector;
    }

    @ServiceResolverOptions(value = "rot", type = "reset-fixture")
    public static final class Rot {}

    @ServiceResolverOptions(value = "rot-a-only", type = "reset-fixture")
    public static final class AOnly {}

    @ServiceResolverOptions(value = "rot-b-only", type = "reset-fixture")
    public static final class BOnly {}

    /** Declared in both generations; a caller resolver of the same name wins and must be preserved. */
    @ServiceResolverOptions(value = "rot-borrowed", type = "reset-fixture")
    public static final class Borrowed {}

    public static final class Fixture implements IGuiceDiscovery<Fixture> {
        @Override
        public Collection<Class<?>> classes() {
            return switch (System.getProperty("guicedee.test.rotation", "")) {
                case "a" -> List.of(Rot.class, AOnly.class, Borrowed.class);
                case "b" -> List.of(Rot.class, BOnly.class, Borrowed.class);
                default -> List.of();
            };
        }
    }

    record Created(String credentialsAndPort, AddressResolver<ServiceAddress> resolver) {}

    /** Records what each resolver factory call was handed. */
    public static final class Provider implements IServiceResolverProvider<Provider> {
        static final Map<String, List<Created>> created = new ConcurrentHashMap<>();

        @Override
        public String type() {
            return "reset-fixture";
        }

        @Override
        public AddressResolver<ServiceAddress> create(String name, ServiceResolverOptions options) {
            AddressResolver<ServiceAddress> resolver = AddressResolver.mappingResolver(
                    ignored -> List.of(SocketAddress.inetSocketAddress(options.consulPort(), "127.0.0.1")));
            created.computeIfAbsent(name, key -> new ArrayList<>())
                    .add(new Created(
                            options.consulToken() + "|" + options.kubeBearerToken() + "|" + options.consulPort(),
                            resolver));
            return resolver;
        }
    }
}
