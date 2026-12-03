package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.Namespaced;
import io.fabric8.kubernetes.client.CustomResource;
import io.fabric8.kubernetes.model.annotation.Group;
import io.fabric8.kubernetes.model.annotation.Version;
import java.time.Instant;

/**
 * A dataset's Label Studio, as the dataset operator runs it. Named as the dataset: the operator
 * derives the rest from the name. The CRD is generated from this class
 * (deploy/base/operator/datasets.yaml, DatasetCrdTest).
 */
@Group("vidstream.tanhoangkhoanguyen.github.io")
@Version("v1")
public class Dataset extends CustomResource<Dataset.Spec, Dataset.Status> implements Namespaced {

  /**
   * @param ready Label Studio answers and its certificate is issued
   */
  public record Status(boolean ready) {}

  /**
   * @param activeAt when the web node last saw it used, at most a minute stale; it runs while this
   *     is recent (null: never used)
   */
  public record Spec(Instant activeAt) {}

  /** The name of its instance's resources: Secret, database and role, Deployment, … */
  static String instanceName(String dataset) {
    return "ls-" + dataset;
  }
}
