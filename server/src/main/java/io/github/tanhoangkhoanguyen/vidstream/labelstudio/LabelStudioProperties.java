package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Each dataset's Label Studio, and what it reaches; web role only.
 *
 * @param key derives each instance's secrets ({@link InstanceSecrets}); a secret: set it by
 *     environment ({@code VIDSTREAM_LABELSTUDIO_KEY})
 * @param url an instance's API, {@code {dataset}} replaced: the compose service {@code
 *     ls-<dataset>}
 * @param s3Endpoint Garage, as Label Studio reaches it on the hooks network
 * @param hooks the web node, as Label Studio reaches it on the hooks network: webhooks go there
 */
@ConfigurationProperties("vidstream.label-studio")
public record LabelStudioProperties(
    String key,
    @DefaultValue("http://ls-{dataset}:8000") String url,
    @DefaultValue("http://s3.internal:3900") URI s3Endpoint,
    @DefaultValue("http://hooks.internal:8080") URI hooks) {

  public URI url(String dataset) {
    return URI.create(url.replace("{dataset}", dataset));
  }
}
