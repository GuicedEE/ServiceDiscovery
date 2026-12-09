open module com.guicedee.vertx.servicediscovery.test {
    requires transitive com.guicedee.vertx.servicediscovery;
    requires com.guicedee.runtime.autoconfigure;
    requires com.guicedee.guicedinjection;
    requires com.google.guice;
    requires io.vertx.core;
    requires io.vertx.serviceresolver;
    requires org.junit.jupiter;

    provides com.guicedee.client.services.IGuiceDiscovery with
            com.guicedee.vertx.servicediscovery.test.ResolverSpiDiscoveryTest.Fixture,
            com.guicedee.vertx.servicediscovery.test.ResolverRotationTest.Fixture;
    provides com.guicedee.vertx.servicediscovery.IServiceResolverProvider with
            com.guicedee.vertx.servicediscovery.test.ResolverRotationTest.Provider;
}
