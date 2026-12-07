package com.guicedee.vertx.servicediscovery.test;

import com.guicedee.client.services.IGuiceDiscovery;
import com.guicedee.client.IGuiceContext;
import com.guicedee.vertx.servicediscovery.ServiceResolverRegistry;
import com.guicedee.vertx.servicediscovery.implementations.ServiceResolverPreStartup;
import com.guicedee.vertx.servicediscovery.test.kubepackage.KubeServiceClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

public class ResolverSpiDiscoveryTest {
    @Test
    void discoversPackageOptionsWithoutClassGraph(@TempDir Path work) throws Exception {
        // Discovery caches ServiceLoader providers for the lifetime of a JVM.
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        String modulePath = System.getProperty("jdk.module.path")
                + File.pathSeparator
                + Path.of(getClass()
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toURI());
        Path output = work.resolve("discovery.log");
        Process child = new ProcessBuilder(
                        java.toString(),
                        "-DGUICEDEE_DISCOVERY_MODE=spi",
                        "-Dguicedee.test.resolver.spi=true",
                        "--module-path",
                        modulePath,
                        "-m",
                        getClass().getModule().getName() + "/" + getClass().getName())
                .directory(work.toFile())
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start();
        try {
            assertTrue(child.waitFor(15, TimeUnit.SECONDS), "Resolver SPI fixture timed out");
            assertEquals(0, child.exitValue(), Files.readString(output));
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        var context = IGuiceContext.instance();
        var borrowed = io.vertx.core.net.AddressResolver.<io.vertx.serviceresolver.ServiceAddress>mappingResolver(
                ignored -> List.of(io.vertx.core.net.SocketAddress.inetSocketAddress(1234, "127.0.0.1")));
        ServiceResolverRegistry.getResolvers().put("borrowed", borrowed);
        try {
            System.setProperty("SERVICE_RESOLVER_TEST_KUBE_KUBE_PORT", "1234");
            var firstInjector = start(context);
            var named = ServiceResolverPreStartup.getNamedResolverOptions();
            assertEquals("kubernetes", named.get("test-kube").type());
            assertEquals(1234, named.get("test-kube").kubePort());
            var packages = ServiceResolverPreStartup.getPackageResolverOptions();
            assertEquals("test-kube", packages.get(KubeServiceClient.class.getPackageName()).value());
            var key = com.google.inject.Key.get(
                    new com.google.inject.TypeLiteral<io.vertx.core.net.AddressResolver<io.vertx.serviceresolver.ServiceAddress>>() {},
                    com.google.inject.name.Names.named("test-kube"));
            var first = firstInjector.getInstance(key);
            assertSame(first, ServiceResolverRegistry.getResolver("test-kube"));
            context.destroy();
            assertTrue(named.isEmpty());
            assertTrue(packages.isEmpty());
            assertFalse(ServiceResolverRegistry.getResolvers().containsKey("test-kube"));

            System.setProperty("SERVICE_RESOLVER_TEST_KUBE_KUBE_PORT", "2345");
            var secondInjector = start(context);
            assertEquals(2345, named.get("test-kube").kubePort());
            assertNotSame(first, secondInjector.getInstance(key));
            assertSame(borrowed, ServiceResolverRegistry.getResolver("borrowed"));
        } finally {
            context.destroy();
            assertSame(borrowed, ServiceResolverRegistry.getResolvers().remove("borrowed"));
        }
    }

    private static com.google.inject.Injector start(IGuiceContext context) throws Exception {
        IGuiceContext.registerModule(ResolverSpiDiscoveryTest.class);
        var injector = context.inject();
        context.getLoadingFinished().toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS);
        return injector;
    }

    public static final class Fixture implements IGuiceDiscovery<Fixture> {
        @Override
        public Collection<Package> packages() {
            return Boolean.getBoolean("guicedee.test.resolver.spi")
                    ? List.of(KubeServiceClient.class.getPackage())
                    : List.of();
        }
    }
}
