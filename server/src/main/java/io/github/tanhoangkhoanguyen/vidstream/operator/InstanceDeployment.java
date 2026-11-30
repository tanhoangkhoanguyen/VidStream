package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.CRUDKubernetesDependentResource;

/** Label Studio itself; removed with the {@link Dataset}. */
class InstanceDeployment extends CRUDKubernetesDependentResource<Deployment, Dataset> {

  private final Manifest manifest;

  InstanceDeployment(Manifest manifest) {
    super(Deployment.class);
    this.manifest = manifest;
  }

  @Override
  protected Deployment desired(Dataset dataset, Context<Dataset> context) {
    return manifest.desired(Deployment.class, dataset, context);
  }
}
