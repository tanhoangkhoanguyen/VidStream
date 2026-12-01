package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.github.tanhoangkhoanguyen.vidstream.config.VidStreamProperties;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.InstanceSecrets;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioProperties;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.EventSourceContext;
import io.javaoperatorsdk.operator.api.reconciler.EventSourceUtils;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.javaoperatorsdk.operator.api.reconciler.dependent.DependentResource;
import io.javaoperatorsdk.operator.processing.event.source.EventSource;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Brings up a dataset's Label Studio. Its Kubernetes resources are standalone dependents, so they
 * can take Spring beans; each is watched, and put back if changed.
 */
@Component
@Profile("operator")
@ControllerConfiguration
class DatasetReconciler implements Reconciler<Dataset> {

  private final InstanceDatabase database;
  private final List<DependentResource<?, Dataset>> resources;

  DatasetReconciler(
      InstanceDatabase database,
      InstanceSecrets secrets,
      VidStreamProperties props,
      LabelStudioProperties labelStudio) {
    this.database = database;
    var config =
        Map.of(
            "domain", Objects.requireNonNull(props.domain(), "vidstream.domain is not set"),
            "image",
                Objects.requireNonNull(
                    labelStudio.image(), "vidstream.label-studio.image is not set"));
    this.resources =
        List.of(
            new InstanceSecret(secrets),
            new InstanceVolume(new Manifest("pvc.yaml", config)),
            new InstanceDeployment(new Manifest("deployment.yaml", config)),
            new InstanceService(new Manifest("service.yaml", config)),
            new InstanceCertificate(new Manifest("certificate.yaml", config)),
            new InstanceRoute(new Manifest("ingressroute.yaml", config)));
  }

  @Override
  public List<EventSource<?, Dataset>> prepareEventSources(EventSourceContext<Dataset> context) {
    return EventSourceUtils.dependentEventSources(
        context, resources.toArray(DependentResource[]::new));
  }

  @Override
  public UpdateControl<Dataset> reconcile(Dataset dataset, Context<Dataset> context) {
    database.ensure(dataset.getMetadata().getName());
    resources.forEach(r -> r.reconcile(dataset, context));
    dataset.setStatus(new Dataset.Status(false));
    return UpdateControl.patchStatus(dataset);
  }
}
