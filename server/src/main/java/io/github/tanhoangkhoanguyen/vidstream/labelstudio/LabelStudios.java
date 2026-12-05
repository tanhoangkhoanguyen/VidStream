package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import java.time.Duration;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * The client of a dataset's Label Studio. Taking one marks the instance used and waits until it is
 * up: a stopped one starts in about 30 s. Not up within {@link #START}: its calls fail, and the
 * caller retries.
 */
@Component
@Profile("web")
public class LabelStudios {

  static final Duration START = Duration.ofMinutes(2);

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
    instances.awaitReady(dataset, START);
    return clientOf(dataset);
  }

  /** The client of a running instance, without marking it used: none if it is stopped. */
  public Optional<LabelStudioClient> running(String dataset) {
    return instances.ready(dataset) ? Optional.of(clientOf(dataset)) : Optional.empty();
  }

  // A copy of the builder: the shared one would keep this instance's base URL and token.
  private LabelStudioClient clientOf(String dataset) {
    return new LabelStudioClient(builder.clone(), props.url(dataset), secrets.apiToken(dataset));
  }
}
