package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** The client of a dataset's Label Studio. */
@Component
@Profile("web")
public class LabelStudios {

  private final RestClient.Builder builder;
  private final LabelStudioProperties props;
  private final InstanceSecrets secrets;

  public LabelStudios(
      RestClient.Builder builder, LabelStudioProperties props, InstanceSecrets secrets) {
    this.builder = builder;
    this.props = props;
    this.secrets = secrets;
  }

  public LabelStudioClient client(String dataset) {
    // A copy: the shared builder would keep this instance's base URL and token.
    return new LabelStudioClient(builder.clone(), props.url(dataset), secrets.apiToken(dataset));
  }
}
