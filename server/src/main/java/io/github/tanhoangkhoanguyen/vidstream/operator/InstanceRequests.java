package io.github.tanhoangkhoanguyen.vidstream.operator;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.Instances;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The web node's side: a {@link Dataset} per dataset, applied server-side. Unchanged, it is not
 * written again; the operator's status stays.
 */
@Component
@Profile("web")
public class InstanceRequests implements Instances {

  private final KubernetesClient client;

  public InstanceRequests(KubernetesClient client) {
    this.client = client;
  }

  @Override
  public void request(String dataset) {
    var resource = new Dataset();
    resource.setMetadata(new ObjectMetaBuilder().withName(dataset).build());
    client.resource(resource).fieldManager("vidstream-web").serverSideApply();
  }
}
