package io.github.tanhoangkhoanguyen.vidstream.operator;

import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import java.io.FileInputStream;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.testcontainers.k3s.K3sContainer;
import org.testcontainers.utility.DockerImageName;

/** The operator role on a real k3s (as on A1). */
@SpringBootTest(
    properties = {
      "vidstream.role=operator",
      "vidstream.label-studio.key=test-label-studio-key-0123456789abcdef",
      "management.server.port=0"
    })
@Import(OperatorIT.K3s.class)
class OperatorIT {

  static final K3sContainer K3S =
      new K3sContainer(DockerImageName.parse("rancher/k3s:v1.37.2-k3s1"));

  @TestConfiguration(proxyBeanMethods = false)
  static class K3s {
    @Bean(destroyMethod = "close")
    @Primary
    KubernetesClient k3s() {
      return client();
    }
  }

  /** As a pod's: in a namespace (k3s's kubeconfig names none). */
  static KubernetesClient client() {
    var config = Config.fromKubeconfig(K3S.getKubeConfigYaml());
    config.setNamespace("default");
    return new KubernetesClientBuilder().withConfig(config).build();
  }

  @BeforeAll
  static void startK3s() throws Exception {
    K3S.start();
    try (var client = client();
        var crd = new FileInputStream("../deploy/base/operator/datasets.yaml")) {
      var applied = client.apiextensions().v1().customResourceDefinitions().load(crd).create();
      client
          .apiextensions()
          .v1()
          .customResourceDefinitions()
          .resource(applied)
          .waitUntilCondition(
              c ->
                  c.getStatus() != null
                      && c.getStatus().getConditions().stream()
                          .anyMatch(x ->
                              x.getType().equals("Established") && x.getStatus().equals("True")),
              1,
              TimeUnit.MINUTES);
    }
  }

  @AfterAll
  static void stopK3s() {
    K3S.stop();
  }

  @Autowired KubernetesClient k8s;

  @Test
  void aNewDatasetIsNotReadyYet() {
    var dataset = new Dataset();
    dataset.setMetadata(new ObjectMetaBuilder().withName("music-2026").build());
    k8s.resource(dataset).create();

    await()
        .atMost(Duration.ofMinutes(1))
        .until(() -> {
          var status = k8s.resources(Dataset.class).withName("music-2026").get().getStatus();
          return status != null && !status.ready();
        });
  }
}
