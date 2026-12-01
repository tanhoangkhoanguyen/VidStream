package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.CRUDKubernetesDependentResource;
import java.time.Duration;
import java.time.Instant;

/**
 * Label Studio itself; removed with the {@link Dataset}. One replica while the dataset was used
 * within the idle time, none otherwise.
 */
class InstanceDeployment extends CRUDKubernetesDependentResource<Deployment, Dataset> {

  private final Manifest manifest;
  private final Duration idle;

  InstanceDeployment(Manifest manifest, Duration idle) {
    super(Deployment.class);
    this.manifest = manifest;
    this.idle = idle;
  }

  /** How long it stays up if unused from now on; zero: it is to be stopped. */
  Duration awake(Dataset dataset) {
    var spec = dataset.getSpec();
    if (spec == null || spec.activeAt() == null) return Duration.ZERO;
    var left = Duration.between(Instant.now(), spec.activeAt().plus(idle));
    return left.isNegative() ? Duration.ZERO : left;
  }

  @Override
  protected Deployment desired(Dataset dataset, Context<Dataset> context) {
    var deployment = manifest.desired(Deployment.class, dataset, context);
    deployment.getSpec().setReplicas(awake(dataset).isZero() ? 0 : 1);
    return deployment;
  }
}
