package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.javaoperatorsdk.operator.api.reconciler.Context;
import io.javaoperatorsdk.operator.api.reconciler.ControllerConfiguration;
import io.javaoperatorsdk.operator.api.reconciler.Reconciler;
import io.javaoperatorsdk.operator.api.reconciler.UpdateControl;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Brings up a dataset's Label Studio. */
@Component
@Profile("operator")
@ControllerConfiguration
class DatasetReconciler implements Reconciler<Dataset> {

  @Override
  public UpdateControl<Dataset> reconcile(Dataset dataset, Context<Dataset> context) {
    dataset.setStatus(new Dataset.Status(false));
    return UpdateControl.patchStatus(dataset);
  }
}
