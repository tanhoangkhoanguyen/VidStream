package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.S3Source;
import io.github.tanhoangkhoanguyen.vidstream.storage.ClipStore;
import io.github.tanhoangkhoanguyen.vidstream.storage.GarageAdmin;
import io.github.tanhoangkhoanguyen.vidstream.storage.S3Properties;
import java.util.Map;
import java.util.OptionalLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

/**
 * Gives a dataset's Label Studio its project, clip storage and webhook (#117). Safe to rerun: what
 * exists is put back (all but the label config, which annotators edit), nothing is made twice; a
 * crash between steps is mended by the next run.
 */
@Component
@Profile("web")
public class LabelStudioSetup {

  static final String STORAGE = "clips";

  /** The webhook's proof of which instance sent it. */
  public static final String SECRET_HEADER = "X-Vidstream-Secret";

  interface ReadKeys {
    void allowRead(String bucket, String keyId, String secret);
  }

  private final LabelStudios instances;
  private final LabelStudioProperties props;
  private final InstanceSecrets secrets;
  private final String region;
  private final ReadKeys readKeys;

  @Autowired
  LabelStudioSetup(
      LabelStudios instances,
      LabelStudioProperties props,
      InstanceSecrets secrets,
      S3Properties s3,
      GarageAdmin garage) {
    this(instances, props, secrets, s3, garage::allowRead);
  }

  LabelStudioSetup(
      LabelStudios instances,
      LabelStudioProperties props,
      InstanceSecrets secrets,
      S3Properties s3,
      ReadKeys readKeys) {
    this.instances = instances;
    this.props = props;
    this.secrets = secrets;
    this.region = s3.region();
    this.readKeys = readKeys;
  }

  /**
   * The dataset's project ID.
   *
   * @param stored the ID from the last run: annotators can rename the project, so it is found by
   *     its ID (and renamed back) before its title
   */
  public long ensure(String name, OptionalLong stored) {
    var ls = instances.client(name);
    long project = project(ls, name, stored);

    // Its own key, read-only: Label Studio checks it on the bucket when the storage is saved.
    var bucket = ClipStore.bucket(name);
    readKeys.allowRead(bucket, secrets.s3KeyId(name), secrets.s3Secret(name));
    var source =
        new S3Source(
            STORAGE,
            bucket,
            props.s3Endpoint(),
            region,
            secrets.s3KeyId(name),
            secrets.s3Secret(name));
    ls.s3Storages(project).stream()
        .filter(s -> s.title().equals(STORAGE))
        .findFirst()
        .ifPresentOrElse(
            s -> ls.updateS3Storage(s.id(), project, source),
            () -> ls.createS3Storage(project, source));

    var url = props.hooks().resolve("/internal/webhooks/label-studio/" + name);
    var headers = Map.of(SECRET_HEADER, secrets.webhookSecret(name));
    // Annotators can edit or delete webhooks (CE): each run puts it back.
    ls.webhooks(project).stream()
        .filter(w -> w.url().equals(url.toString()))
        .findFirst()
        .ifPresentOrElse(
            w -> ls.replaceWebhook(w.id(), project, url, headers),
            () -> ls.createWebhook(project, url, headers));
    return project;
  }

  private static long project(LabelStudioClient ls, String name, OptionalLong stored) {
    if (stored.isPresent()) {
      try {
        return ls.updateProject(stored.getAsLong(), name).id();
      } catch (HttpClientErrorException.NotFound e) {
        // Deleted in Label Studio: found by title or made again.
      }
    }
    return ls.project(name)
        .map(p -> ls.updateProject(p.id(), name))
        .orElseGet(() -> ls.createProject(name, LabelConfig.INITIAL))
        .id();
  }
}
