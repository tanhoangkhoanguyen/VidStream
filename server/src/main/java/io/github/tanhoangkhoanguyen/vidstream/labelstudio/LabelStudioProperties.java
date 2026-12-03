package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Each dataset's Label Studio, and what it reaches; web and operator roles.
 *
 * @param key derives each instance's secrets ({@link InstanceSecrets}); a secret: set it by
 *     environment ({@code VIDSTREAM_LABELSTUDIO_KEY})
 * @param url an instance's API, {@code {dataset}} replaced: the Service {@code ls-<dataset>}
 * @param s3Endpoint Garage, as Label Studio reaches it: a host with a dot, at an address its SSRF
 *     list allows (deploy/base/label-studio/ssrf.env)
 * @param hooks the web node, as Label Studio reaches it (as {@code s3Endpoint}): webhooks go there
 * @param image the patched Label Studio image (deploy/label-studio), which the operator runs
 */
@ConfigurationProperties("vidstream.label-studio")
public record LabelStudioProperties(
    String key,
    @DefaultValue("http://ls-{dataset}:8000") String url,
    @DefaultValue("http://garage.vidstream.svc.cluster.local:3900") URI s3Endpoint,
    @DefaultValue("http://web.vidstream.svc.cluster.local:8080") URI hooks,
    String image) {

  public URI url(String dataset) {
    return URI.create(url.replace("{dataset}", dataset));
  }
}
