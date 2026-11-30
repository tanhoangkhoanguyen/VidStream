package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.javaoperatorsdk.operator.Operator;
import io.javaoperatorsdk.operator.api.reconciler.Constants;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * The operator role: JOSDK (docs/spikes/k3s.md) on the cluster its pod runs in, watching only its
 * own namespace.
 */
@Configuration(proxyBeanMethods = false)
@Profile("operator")
class OperatorConfig {

  /** In a pod: its service account and namespace. */
  @Bean(destroyMethod = "close")
  KubernetesClient kubernetesClient() {
    return new KubernetesClientBuilder().build();
  }

  @Bean(destroyMethod = "stop")
  Operator operator(KubernetesClient client, DatasetReconciler reconciler) {
    var operator = new Operator(o -> o.withKubernetesClient(client));
    operator.register(reconciler, c -> c.settingNamespaces(Constants.WATCH_CURRENT_NAMESPACE));
    operator.start();
    return operator;
  }
}
