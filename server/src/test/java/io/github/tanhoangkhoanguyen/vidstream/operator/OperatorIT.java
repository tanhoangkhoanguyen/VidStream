package io.github.tanhoangkhoanguyen.vidstream.operator;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.awaitility.Awaitility.await;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.GenericKubernetesResourceList;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentStatusBuilder;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.dsl.NonNamespaceOperation;
import io.fabric8.kubernetes.client.dsl.Resource;
import io.fabric8.kubernetes.client.dsl.RollableScalableResource;
import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.InstanceSecrets;
import java.io.FileInputStream;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.testcontainers.k3s.K3sContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The operator role on a real k3s (as on A1), with Postgres as its superuser. No pods: k3s runs no
 * deployment controller, and the test writes each Deployment's status. Whether Label Studio really
 * runs is the k3d smoke test's.
 */
@SpringBootTest(
    properties = {
      "vidstream.role=operator",
      "vidstream.label-studio.key=" + OperatorIT.KEY,
      "vidstream.label-studio.image=vidstream-label-studio:it",
      "vidstream.domain=vidstream.test",
      "vidstream.operator.idle=10m",
      "management.server.port=0"
    })
@Import({OperatorIT.K3s.class, PostgresTestConfig.class})
class OperatorIT {

  static final K3sContainer K3S =
      new K3sContainer(DockerImageName.parse("rancher/k3s:v1.37.2-k3s1"));

  static {
    K3S.withCommand(
        "server",
        "--disable=traefik",
        "--tls-san=" + K3S.getHost(),
        "--kube-controller-manager-arg=controllers=*,-deployment-controller");
  }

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

  /** Ours, and the stand-ins of Traefik's and cert-manager's. */
  static final List<String> CRDS =
      List.of("../deploy/base/operator/datasets.yaml", "src/test/resources/operator/crds.yaml");

  @BeforeAll
  static void startK3s() throws Exception {
    K3S.start();
    try (var client = client()) {
      for (var file : CRDS) {
        try (var in = new FileInputStream(file)) {
          for (var crd : client.load(in).create()) {
            client
                .apiextensions()
                .v1()
                .customResourceDefinitions()
                .withName(crd.getMetadata().getName())
                .waitUntilCondition(
                    c ->
                        c.getStatus() != null
                            && c.getStatus().getConditions().stream()
                                .anyMatch(x ->
                                    x.getType().equals("Established")
                                        && x.getStatus().equals("True")),
                    1,
                    TimeUnit.MINUTES);
          }
        }
      }
    }
  }

  @AfterAll
  static void stopK3s() {
    K3S.stop();
  }

  static final String KEY = "test-label-studio-key-0123456789abcdef";

  @Autowired KubernetesClient k8s;
  @Autowired PostgreSQLContainer postgres;
  InstanceRequests requests;

  @AfterEach
  void closeRequests() {
    if (requests != null) requests.close();
  }

  @Test
  void aNewDatasetGetsItsInstanceWhichOnlyItsDataOutlives() throws SQLException {
    // As the web node asks; again changes nothing.
    requests = new InstanceRequests(k8s);
    requests.request("music-2026");
    requests.request("music-2026");
    // Used: recorded in the background, at most once a minute; a request leaves it.
    requests.markUsed("music-2026");
    var used = k8s.resources(Dataset.class).withName("music-2026");
    await()
        .atMost(Duration.ofMinutes(1))
        .until(() -> used.get().getSpec() != null && used.get().getSpec().activeAt() != null);
    var activeAt = used.get().getSpec().activeAt();
    requests.markUsed("music-2026");
    requests.request("music-2026");
    await()
        .during(Duration.ofSeconds(3))
        .atMost(Duration.ofSeconds(10))
        .until(() -> activeAt.equals(used.get().getSpec().activeAt()));

    var secret = k8s.secrets().withName("ls-music-2026");
    await().atMost(Duration.ofMinutes(1)).until(() -> secret.get() != null);
    var secrets = new InstanceSecrets(KEY);
    assertThat(decoded(secret.get()))
        .containsOnly(
            entry("POSTGRE_PASSWORD", secrets.dbPassword("music-2026")),
            entry("SECRET_KEY", secrets.djangoSecretKey("music-2026")),
            entry("LABEL_STUDIO_USER_TOKEN", secrets.apiToken("music-2026")),
            entry("VIDSTREAM_GATE_SECRET", secrets.gateSecret("music-2026")));
    assertThat(secret.get().getMetadata().getOwnerReferences())
        .singleElement()
        .satisfies(o -> assertThat(o.getKind()).isEqualTo("Dataset"));
    await()
        .atMost(Duration.ofMinutes(1))
        .until(() -> {
          var status = k8s.resources(Dataset.class).withName("music-2026").get().getStatus();
          return status != null && !status.ready();
        });

    // Changed by hand: put back.
    secret.edit(s -> {
      s.getData().put("SECRET_KEY", "Z3Vlc3M=");
      return s;
    });
    await()
        .atMost(Duration.ofMinutes(1))
        .until(() ->
            decoded(secret.get()).get("SECRET_KEY").equals(secrets.djangoSecretKey("music-2026")));

    // Made once, signed in to with the Secret's password after a rerun.
    var url =
        "jdbc:postgresql://%s:%d/ls-music-2026"
            .formatted(postgres.getHost(), postgres.getMappedPort(5432));
    try (var db =
            DriverManager.getConnection(url, "ls-music-2026", secrets.dbPassword("music-2026"));
        var rs =
            db.createStatement()
                .executeQuery(
                    "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = current_database()")) {
      assertThat(rs.next()).isTrue();
      assertThat(rs.getString(1)).isEqualTo("ls-music-2026");
    }

    var deployment = k8s.apps().deployments().withName("ls-music-2026");
    await().atMost(Duration.ofMinutes(1)).until(() -> deployment.get() != null);
    var pod = deployment.get().getSpec().getTemplate().getSpec();
    var container = pod.getContainers().getFirst();
    var migrate = pod.getInitContainers().getFirst();
    assertThat(container.getImage()).isEqualTo("vidstream-label-studio:it");
    // The YAML's anchors resolved: the migration has the same environment.
    assertThat(migrate.getEnv()).isEqualTo(container.getEnv()).isNotEmpty();
    assertThat(migrate.getEnvFrom()).isEqualTo(container.getEnvFrom());
    assertThat(container.getEnv())
        .anySatisfy(e -> {
          assertThat(e.getName()).isEqualTo("LABEL_STUDIO_HOST");
          assertThat(e.getValue()).isEqualTo("https://music-2026.vidstream.test");
        });
    var service = k8s.services().withName("ls-music-2026");
    var volume = k8s.persistentVolumeClaims().withName("ls-music-2026");
    await()
        .atMost(Duration.ofMinutes(1))
        .until(() -> service.get() != null && volume.get() != null);
    assertThat(service.get().getSpec().getSelector())
        .isEqualTo(deployment.get().getSpec().getSelector().getMatchLabels());

    var route = generic("traefik.io/v1alpha1", "IngressRoute").withName("ls-music-2026");
    var certificate = generic("cert-manager.io/v1", "Certificate").withName("ls-music-2026");
    await()
        .atMost(Duration.ofMinutes(1))
        .until(() -> route.get() != null && certificate.get() != null);
    assertThat(route.get().<String>get("spec", "routes", 0, "match"))
        .isEqualTo("Host(`music-2026.vidstream.test`)");
    assertThat(route.get().<String>get("spec", "routes", 0, "services", 0, "name"))
        .isEqualTo("ls-music-2026");
    assertThat(route.get().<String>get("spec", "tls", "secretName"))
        .isEqualTo(certificate.get().<String>get("spec", "secretName"));
    assertThat(certificate.get().<String>get("spec", "dnsNames", 0))
        .isEqualTo("music-2026.vidstream.test");

    // Ready once Label Studio runs and its certificate is issued (both by hand here).
    var status = k8s.resources(Dataset.class).withName("music-2026");
    available(deployment, 1);
    await()
        .during(Duration.ofSeconds(2))
        .atMost(Duration.ofSeconds(5))
        .until(() -> !status.get().getStatus().ready());
    var issued = certificate.get();
    issued.setAdditionalProperty(
        "status", Map.of("conditions", List.of(Map.of("type", "Ready", "status", "True"))));
    k8s.resource(issued).updateStatus();
    await().atMost(Duration.ofMinutes(1)).until(() -> status.get().getStatus().ready());
    // As the web node sees it.
    assertThat(requests.awaitReady("music-2026", Duration.ofMinutes(1))).isTrue();

    // Unused for the idle time: stopped when it is up, with no event to wake the operator.
    usedAt(Instant.now().minus(Duration.ofMinutes(10)).plusSeconds(5));
    await()
        .atMost(Duration.ofMinutes(1))
        .until(() -> deployment.get().getSpec().getReplicas() == 0);
    available(deployment, 0);
    await().atMost(Duration.ofMinutes(1)).until(() -> !status.get().getStatus().ready());
    await().atMost(Duration.ofMinutes(1)).until(() -> !requests.ready("music-2026"));
    // Used again: started.
    usedAt(Instant.now());
    await()
        .atMost(Duration.ofMinutes(1))
        .until(() -> deployment.get().getSpec().getReplicas() == 1);

    // Deleted: the instance goes, its files and database stay.
    k8s.resources(Dataset.class).withName("music-2026").delete();
    await()
        .atMost(Duration.ofMinutes(1))
        .until(() ->
            Stream.of(deployment, service, secret, route, certificate)
                .allMatch(r -> r.get() == null));
    assertThat(volume.get()).isNotNull();
  }

  /** As the deployment controller would report it. */
  static void available(RollableScalableResource<Deployment> deployment, int replicas) {
    deployment.editStatus(d -> {
      d.setStatus(
          new DeploymentStatusBuilder()
              .withReplicas(replicas)
              .withReadyReplicas(replicas)
              .withAvailableReplicas(replicas)
              .build());
      return d;
    });
  }

  /** As the web node records it. */
  void usedAt(Instant time) {
    k8s.resources(Dataset.class)
        .withName("music-2026")
        .edit(d -> {
          d.setSpec(new Dataset.Spec(time));
          return d;
        });
  }

  NonNamespaceOperation<
          GenericKubernetesResource,
          GenericKubernetesResourceList,
          Resource<GenericKubernetesResource>>
      generic(String apiVersion, String kind) {
    return k8s.genericKubernetesResources(apiVersion, kind).inNamespace("default");
  }

  static Map<String, String> decoded(Secret secret) {
    return secret.getData().entrySet().stream()
        .collect(
            toMap(
                Map.Entry::getKey,
                e -> new String(Base64.getDecoder().decode(e.getValue()), UTF_8)));
  }
}
