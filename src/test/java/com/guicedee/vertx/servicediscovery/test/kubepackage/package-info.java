@ServiceResolverOptions(
        value = "test-kube",
        type = "kubernetes",
        kubeHost = "127.0.0.1",
        kubePort = 16443,
        kubeNamespace = "test-ns")
package com.guicedee.vertx.servicediscovery.test.kubepackage;

import com.guicedee.vertx.servicediscovery.ServiceResolverOptions;
