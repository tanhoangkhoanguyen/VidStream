package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.api.model.apps.DeploymentStatus;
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
 * can take Spring beans; each is watched, and put back if changed. Their events reconcile again; a
 * running instance also when its idle time is up.
 */
@Component
@Profile("operator")
@ControllerConfiguration
class DatasetReconciler implements Reconciler<Dataset> {

  private final InstanceDatabase database;
  private final InstanceDeployment deployment;
  private final InstanceCertificate certificate;
  private final List<DependentResource<?, Dataset>> resources;

  DatasetReconciler(
      InstanceDatabase database,
      InstanceSecrets secrets,
      VidStreamProperties props,
      LabelStudioProperties labelStudio,
      OperatorProperties operator) {
    this.database = database;
    var config =
        Map.of(
            "domain", Objects.requireNonNull(props.domain(), "vidstream.domain is not set"),
            "image",
                Objects.requireNonNull(
                    labelStudio.image(), "vidstream.label-studio.image is not set"));
    this.deployment =
        new InstanceDeployment(new Manifest("deployment.yaml", config), operator.idle());
    this.certificate = new InstanceCertificate(new Manifest("certificate.yaml", config));
    this.resources =
        List.of(
            new InstanceSecret(secrets),
            new InstanceVolume(new Manifest("pvc.yaml", config)),
            deployment,
            new InstanceService(new Manifest("service.yaml", config)),
            certificate,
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
    var status = new Dataset.Status(running(dataset, context) && issued(dataset, context));
    UpdateControl<Dataset> control;
    if (status.equals(dataset.getStatus())) control = UpdateControl.noUpdate();
    else {
      dataset.setStatus(status);
      control = UpdateControl.patchStatus(dataset);
    }
    // A newer activeAt reconciles sooner, and its schedule replaces this one.
    var awake = deployment.awake(dataset);
    return awake.isZero() ? control : control.rescheduleAfter(awake);
  }

  // Not the Available condition: it holds at 0 replicas too.
  private boolean running(Dataset dataset, Context<Dataset> context) {
    return deployment
        .getSecondaryResource(dataset, context)
        .map(Deployment::getStatus)
        .map(DeploymentStatus::getAvailableReplicas)
        .filter(available -> available > 0)
        .isPresent();
  }

  private boolean issued(Dataset dataset, Context<Dataset> context) {
    return certificate
        .getSecondaryResource(dataset, context)
        .map(c -> c.<List<Map<String, Object>>>get("status", "conditions"))
        .filter(conditions ->
            conditions.stream()
                .anyMatch(c -> "Ready".equals(c.get("type")) && "True".equals(c.get("status"))))
        .isPresent();
  }
}
