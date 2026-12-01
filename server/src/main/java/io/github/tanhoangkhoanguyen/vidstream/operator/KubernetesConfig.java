package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** The cluster, for the web node (it asks for instances) and the operator (it runs them). */
@Configuration(proxyBeanMethods = false)
@Profile({"web", "operator"})
class KubernetesConfig {

  /** In a pod: its service account and namespace. */
  @Bean(destroyMethod = "close")
  KubernetesClient kubernetesClient() {
    return new KubernetesClientBuilder().build();
  }
}
