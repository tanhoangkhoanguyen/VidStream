package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * The client of a dataset's Label Studio. Taking one marks the instance used: it starts if stopped.
 */
@Component
@Profile("web")
public class LabelStudios {

  private final RestClient.Builder builder;
  private final LabelStudioProperties props;
  private final InstanceSecrets secrets;
  private final Instances instances;

  public LabelStudios(
      RestClient.Builder builder,
      LabelStudioProperties props,
      InstanceSecrets secrets,
      Instances instances) {
    this.builder = builder;
    this.props = props;
    this.secrets = secrets;
    this.instances = instances;
  }

  public LabelStudioClient client(String dataset) {
    instances.markUsed(dataset);
    // A copy: the shared builder would keep this instance's base URL and token.
    return new LabelStudioClient(builder.clone(), props.url(dataset), secrets.apiToken(dataset));
  }
}
