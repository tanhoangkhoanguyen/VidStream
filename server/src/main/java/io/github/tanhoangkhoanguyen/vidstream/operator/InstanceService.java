package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.Service;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.CRUDKubernetesDependentResource;

/** Label Studio's address; removed with the {@link Dataset}. */
class InstanceService extends CRUDKubernetesDependentResource<Service, Dataset> {

  private final Manifest manifest;

  InstanceService(Manifest manifest) {
    super(Service.class);
    this.manifest = manifest;
  }

  @Override
  protected Service desired(Dataset dataset, Context<Dataset> context) {
    return manifest.desired(Service.class, dataset, context);
  }
}
