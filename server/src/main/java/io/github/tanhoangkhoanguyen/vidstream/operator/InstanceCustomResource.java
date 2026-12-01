package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.dependent.GarbageCollected;
import io.javaoperatorsdk.operator.processing.GroupVersionKind;
import io.javaoperatorsdk.operator.processing.dependent.Creator;
import io.javaoperatorsdk.operator.processing.dependent.Updater;
import io.javaoperatorsdk.operator.processing.dependent.kubernetes.GenericKubernetesDependentResource;
import java.util.Optional;

/**
 * An instance's resource of a kind fabric8 has no class for (a CRD); removed with the {@link
 * Dataset}. Its CRD must exist before the operator starts.
 */
abstract class InstanceCustomResource extends GenericKubernetesDependentResource<Dataset>
    implements Creator<GenericKubernetesResource, Dataset>,
        Updater<GenericKubernetesResource, Dataset>,
        GarbageCollected<Dataset> {

  private final Manifest manifest;

  InstanceCustomResource(GroupVersionKind kind, Manifest manifest) {
    super(kind);
    this.manifest = manifest;
  }

  @Override
  protected GenericKubernetesResource desired(Dataset dataset, Context<Dataset> context) {
    return manifest.desired(GenericKubernetesResource.class, dataset, context);
  }

  // From its own informer: JOSDK's default looks up by Java type and name, and every kind here is a
  // GenericKubernetesResource named as the instance, so it could return another kind's.
  @Override
  public Optional<GenericKubernetesResource> getSecondaryResource(
      Dataset dataset, Context<Dataset> context) {
    return eventSource().flatMap(s -> s.get(targetSecondaryResourceID(dataset, context)));
  }
}
