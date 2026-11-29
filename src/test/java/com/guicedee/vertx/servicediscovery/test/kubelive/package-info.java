@ServiceResolverOptions(
        value = "kube-live",
        type = "kubernetes",
        kubeHost = "127.0.0.1",
        kubePort = 53369,
        kubeNamespace = "service-discovery-test",
        kubeTrustAll = true)
package com.guicedee.vertx.servicediscovery.test.kubelive;

import com.guicedee.vertx.servicediscovery.ServiceResolverOptions;
