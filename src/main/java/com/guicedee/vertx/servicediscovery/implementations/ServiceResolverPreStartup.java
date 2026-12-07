package com.guicedee.vertx.servicediscovery.implementations;

import com.guicedee.client.utils.ClassLoading;

import com.guicedee.client.utils.Discovery;
import com.guicedee.client.services.lifecycle.IGuicePreStartup;
import com.guicedee.client.services.lifecycle.IGuicePreDestroy;
import com.guicedee.vertx.servicediscovery.ServiceResolverOptions;
import com.guicedee.vertx.servicediscovery.ServiceResolverRegistry;
import io.github.classgraph.ClassInfo;
import io.github.classgraph.PackageInfo;
import io.github.classgraph.ScanResult;
import io.vertx.core.Future;
import lombok.Getter;
import lombok.extern.log4j.Log4j2;

import java.lang.annotation.Annotation;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pre-startup scanner that discovers {@link ServiceResolverOptions} annotations
 * on packages and classes, wraps them with environment variable resolution,
 * and registers resolver configurations for binding.
 */
@Log4j2
public class ServiceResolverPreStartup implements IGuicePreStartup<ServiceResolverPreStartup>,
        IGuicePreDestroy<ServiceResolverPreStartup> {
    /**
     * Package name → resolved options for that package's resolver.
     */
    @Getter
    private static final Map<String, ServiceResolverOptions> packageResolverOptions = new ConcurrentHashMap<>();

    /**
     * Resolver name → resolved options.
     */
    @Getter
    private static final Map<String, ServiceResolverOptions> namedResolverOptions = new ConcurrentHashMap<>();

    @Override
    public void onDestroy() {
        packageResolverOptions.clear();
        namedResolverOptions.clear();
        ServiceResolverRegistry.clearDiscoveredResolvers();
    }

    @Override
    public List<Future<Boolean>> onStartup() {
        var packages = new TreeMap<String, ServiceResolverOptions>();
        var classes = new TreeMap<String, Declaration>();
        for (var pkg : Discovery.registeredPackages()) {
            var options = pkg.getDeclaredAnnotation(ServiceResolverOptions.class);
            if (options != null) packages.put(pkg.getName(), options);
        }
        Discovery.registeredClasses().forEach(type -> addClass(classes, type));

        ScanResult scanResult = Discovery.scanResult();
        if (scanResult != null) {
            scanPackageAnnotations(scanResult, packages);
            for (ClassInfo info : scanResult.getClassesWithAnnotation(ServiceResolverOptions.class)) {
                if (!info.getName().endsWith(".package-info")) addClass(classes, ClassLoading.loadClass(info));
            }
        }

        // Preserve package defaults followed by class overrides, and use the
        // same source order whether declarations came from a scan or SPI.
        var packageOptions = new LinkedHashMap<String, ServiceResolverOptions>();
        var namedOptions = new LinkedHashMap<String, ServiceResolverOptions>();
        packages.forEach((name, options) -> register(packageOptions, namedOptions, name, options));
        classes.values()
                .forEach(declaration ->
                        register(packageOptions, namedOptions, declaration.packageName(), declaration.options()));
        packageResolverOptions.putAll(packageOptions);
        namedResolverOptions.putAll(namedOptions);
        log.info("🔍 Discovered {} service resolver configuration(s)", namedResolverOptions.size());
        return List.of(Future.succeededFuture(true));
    }

    private void scanPackageAnnotations(ScanResult scanResult, Map<String, ServiceResolverOptions> packages) {
        for (PackageInfo info : scanResult.getPackageInfo()) {
            if (info.getDirectAnnotationInfo(ServiceResolverOptions.class.getName()) == null
                    || packages.containsKey(info.getName())) continue;
            var packageInfoName = info.getName() + ".package-info";
            var packageClass = scanResult.getClassInfo(packageInfoName);
            try {
                Class<?> type =
                        packageClass == null ? Class.forName(packageInfoName) : ClassLoading.loadClass(packageClass);
                var options = type.getPackage().getDeclaredAnnotation(ServiceResolverOptions.class);
                if (options == null)
                    throw new IllegalStateException("Missing service resolver package annotation: " + info.getName());
                packages.put(info.getName(), options);
            } catch (ClassNotFoundException failure) {
                throw new IllegalStateException("Cannot load service resolver package: " + info.getName(), failure);
            }
        }
    }

    private static void addClass(Map<String, Declaration> classes, Class<?> type) {
        var options = type.getDeclaredAnnotation(ServiceResolverOptions.class);
        if (options != null) classes.put(type.getName(), new Declaration(type.getPackageName(), options));
    }

    private static void register(
            Map<String, ServiceResolverOptions> packages,
            Map<String, ServiceResolverOptions> names,
            String packageName,
            ServiceResolverOptions source) {
        var wrapped = wrapOptions(source);
        var name = wrapped.value();
        if (name == null
                || name.isBlank()
                || wrapped.type() == null
                || wrapped.type().isBlank())
            throw new IllegalArgumentException("Service resolver requires a name and type in package " + packageName);
        packages.put(packageName, wrapped);
        names.put(name, wrapped);
    }

    private record Declaration(String packageName, ServiceResolverOptions options) {}

    /**
     * Wraps a source annotation with environment variable resolution.
     */
    static ServiceResolverOptions wrapOptions(ServiceResolverOptions source) {
        String rawName = source.value();
        return new ServiceResolverOptions() {
            @Override
            public Class<? extends Annotation> annotationType() {
                return ServiceResolverOptions.class;
            }

            @Override
            public String value() {
                return envForName(rawName, "NAME", source.value());
            }

            @Override
            public String type() {
                return envForName(rawName, "TYPE", source.type());
            }

            @Override
            public String kubeHost() {
                return envForName(rawName, "KUBE_HOST", source.kubeHost());
            }

            @Override
            public int kubePort() {
                return Integer.parseInt(envForName(rawName, "KUBE_PORT", String.valueOf(source.kubePort())));
            }

            @Override
            public String kubeNamespace() {
                return envForName(rawName, "KUBE_NAMESPACE", source.kubeNamespace());
            }

            @Override
            public String srvHost() {
                return envForName(rawName, "SRV_HOST", source.srvHost());
            }

            @Override
            public int srvPort() {
                return Integer.parseInt(envForName(rawName, "SRV_PORT", String.valueOf(source.srvPort())));
            }

            @Override
            public String loadBalancer() {
                return envForName(rawName, "LOAD_BALANCER", source.loadBalancer());
            }

            @Override
            public String consulHost() {
                return envForName(rawName, "CONSUL_HOST", source.consulHost());
            }

            @Override
            public int consulPort() {
                return Integer.parseInt(envForName(rawName, "CONSUL_PORT", String.valueOf(source.consulPort())));
            }

            @Override
            public String consulToken() {
                return envForName(rawName, "CONSUL_TOKEN", source.consulToken());
            }

            @Override
            public String consulDatacenter() {
                return envForName(rawName, "CONSUL_DATACENTER", source.consulDatacenter());
            }

            @Override
            public boolean consulPassingOnly() {
                return Boolean.parseBoolean(
                        envForName(rawName, "CONSUL_PASSING_ONLY", String.valueOf(source.consulPassingOnly())));
            }

            @Override
            public boolean kubeTrustAll() {
                return Boolean.parseBoolean(
                        envForName(rawName, "KUBE_TRUST_ALL", String.valueOf(source.kubeTrustAll())));
            }

            @Override
            public String kubeBearerToken() {
                return envForName(rawName, "KUBE_BEARER_TOKEN", source.kubeBearerToken());
            }
        };
    }

    /**
     * Resolves an environment variable scoped by resolver name.
     * <p>
     * Lookup order:
     * <ol>
     *   <li>{@code SERVICE_RESOLVER_{NORMALIZED_NAME}_{PROPERTY}} — name-specific override</li>
     *   <li>{@code SERVICE_RESOLVER_{PROPERTY}} — global fallback</li>
     *   <li>The supplied {@code defaultValue}</li>
     * </ol>
     */
    public static String envForName(String name, String property, String defaultValue) {
        String normalizedName =
                name.toUpperCase(java.util.Locale.ROOT).replace('-', '_').replace('.', '_');
        return com.guicedee.client.Environment.getSystemPropertyOrEnvironment(
                java.util.List.of(
                        "SERVICE_RESOLVER_" + normalizedName + "_" + property, "SERVICE_RESOLVER_" + property),
                defaultValue);
    }

    @Override
    public Integer sortOrder() {
        return Integer.MIN_VALUE + 90;
    }
}
