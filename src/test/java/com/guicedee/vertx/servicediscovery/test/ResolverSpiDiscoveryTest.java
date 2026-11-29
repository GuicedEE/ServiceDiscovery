package com.guicedee.vertx.servicediscovery.test;

import com.guicedee.client.services.IGuiceDiscovery;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    public static void main(String[] args) {
        assertTrue(new ServiceResolverPreStartup().onStartup().getFirst().result());
        var named = ServiceResolverPreStartup.getNamedResolverOptions();
        assertEquals("kubernetes", named.get("test-kube").type());
        var packages = ServiceResolverPreStartup.getPackageResolverOptions();
        assertEquals(
                "test-kube",
                packages.get(KubeServiceClient.class.getPackageName()).value());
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
