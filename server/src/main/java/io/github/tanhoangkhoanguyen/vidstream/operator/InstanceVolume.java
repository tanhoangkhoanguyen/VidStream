package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.PersistentVolumeClaim;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.CRUDNoGCKubernetesDependentResource;

/** Label Studio's files; kept when the {@link Dataset} is deleted (no owner reference). */
class InstanceVolume extends CRUDNoGCKubernetesDependentResource<PersistentVolumeClaim, Dataset> {

  private final Manifest manifest;

  InstanceVolume(Manifest manifest) {
    super(PersistentVolumeClaim.class);
    this.manifest = manifest;
  }

  @Override
  protected PersistentVolumeClaim desired(Dataset dataset, Context<Dataset> context) {
    return manifest.desired(PersistentVolumeClaim.class, dataset, context);
  }
}
