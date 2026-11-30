package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.InstanceSecrets;
import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.EventSourceContext;
import io.javaoperatorsdk.operator.api.reconciler.EventSourceUtils;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import io.javaoperatorsdk.operator.processing.event.source.EventSource;
import java.util.List;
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
  private final InstanceSecret secret;

  DatasetReconciler(InstanceDatabase database, InstanceSecrets secrets) {
    this.database = database;
    this.secret = new InstanceSecret(secrets);
  }

  @Override
  public List<EventSource<?, Dataset>> prepareEventSources(EventSourceContext<Dataset> context) {
    return EventSourceUtils.dependentEventSources(context, secret);
  }

  @Override
  public UpdateControl<Dataset> reconcile(Dataset dataset, Context<Dataset> context) {
    database.ensure(dataset.getMetadata().getName());
    secret.reconcile(dataset, context);
    dataset.setStatus(new Dataset.Status(false));
    return UpdateControl.patchStatus(dataset);
  }
}
