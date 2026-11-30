package io.github.tanhoangkhoanguyen.vidstream.operator;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.toMap;

import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.InstanceSecrets;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.CRUDKubernetesDependentResource;
import java.util.Base64;
import java.util.Map;

/**
 * A dataset's Label Studio secrets, keyed by its environment variables: the Deployment takes them
 * all. Removed with the {@link Dataset}.
 */
class InstanceSecret extends CRUDKubernetesDependentResource<Secret, Dataset> {

  private final InstanceSecrets secrets;

  InstanceSecret(InstanceSecrets secrets) {
    super(Secret.class);
    this.secrets = secrets;
  }

  static String name(String dataset) {
    return "ls-" + dataset;
  }

  @Override
  protected Secret desired(Dataset dataset, Context<Dataset> context) {
    var name = dataset.getMetadata().getName();
    var env =
        Map.of(
            "POSTGRE_PASSWORD", secrets.dbPassword(name),
            "SECRET_KEY", secrets.djangoSecretKey(name),
            "LABEL_STUDIO_USER_TOKEN", secrets.apiToken(name),
            "VIDSTREAM_GATE_SECRET", secrets.gateSecret(name));
    return new SecretBuilder()
        .withNewMetadata()
        .withName(name(name))
        .withNamespace(dataset.getMetadata().getNamespace())
        .endMetadata()
        .withData(
            env.entrySet().stream()
                .collect(
                    toMap(
                        Map.Entry::getKey,
                        e -> Base64.getEncoder().encodeToString(e.getValue().getBytes(UTF_8)))))
        .build();
  }
}
