package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.tanhoangkhoanguyen.vidstream.http.Http;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * One Label Studio instance's API, called as its admin with a fixed token
 * (docs/spikes/label-studio/sso.md). Errors are Spring's {@code RestClientResponseException}s, with
 * the status and Label Studio's {@code detail}.
 */
public class LabelStudioClient {

  public record Project(
      long id,
      String title,
      @JsonProperty("label_config") String labelConfig,
      @JsonProperty("maximum_annotations") int maximumAnnotations) {}

  private record Projects(List<Project> results) {}

  /** Label Studio never returns the keys. */
  public record S3Storage(long id, String title, String bucket) {}

  /**
   * A dataset's bucket, read with its own read-only key (docs/spikes/clip-storage.md).
   *
   * @param endpoint as Label Studio reaches it, e.g. {@code http://s3.internal:3900}
   */
  public record S3Source(
      String title, String bucket, URI endpoint, String region, String keyId, String secret) {}

  public record Webhook(long id, long project, String url, List<String> actions) {}

  /** Annotations made, changed or deleted: what the server records. */
  private static final List<String> WEBHOOK_ACTIONS =
      List.of("ANNOTATION_CREATED", "ANNOTATION_UPDATED", "ANNOTATIONS_DELETED");

  private final RestClient http;

  public LabelStudioClient(RestClient.Builder builder, URI baseUrl, String token) {
    this.http =
        builder
            .baseUrl(baseUrl)
            // Bodies go with a Content-Length: uwsgi reads a chunked body as empty, so a PATCH
            // "succeeds" and changes nothing.
            .requestFactory(new BufferingClientHttpRequestFactory(Http.requestFactory()))
            .defaultHeader("Authorization", "Token " + token)
            .build();
  }

  /** The project with exactly this title; Label Studio's filter matches any part, in any case. */
  public Optional<Project> project(String title) {
    return http
        .get()
        .uri("/api/projects?title={title}", title)
        .retrieve()
        .body(Projects.class)
        .results()
        .stream()
        .filter(p -> p.title().equals(title))
        .findFirst();
  }

  /** Each task is labeled once: no task goes to a second annotator. */
  public Project createProject(String title, String labelConfig) {
    return http.post()
        .uri("/api/projects")
        .body(Map.of("title", title, "label_config", labelConfig, "maximum_annotations", 1))
        .retrieve()
        .body(Project.class);
  }

  /** Not the label config: annotators edit it. */
  public Project updateProject(long id, String title) {
    return http.patch()
        .uri("/api/projects/{id}", id)
        .body(Map.of("title", title, "maximum_annotations", 1))
        .retrieve()
        .body(Project.class);
  }

  public List<S3Storage> s3Storages(long project) {
    return http.get()
        .uri("/api/storages/s3?project={project}", project)
        .retrieve()
        .body(new ParameterizedTypeReference<>() {});
  }

  public S3Storage createS3Storage(long project, S3Source source) {
    return http.post()
        .uri("/api/storages/s3")
        .body(s3(project, source))
        .retrieve()
        .body(S3Storage.class);
  }

  public S3Storage updateS3Storage(long id, long project, S3Source source) {
    return http.patch()
        .uri("/api/storages/s3/{id}", id)
        .body(s3(project, source))
        .retrieve()
        .body(S3Storage.class);
  }

  /**
   * Proxy mode ({@code presign: false}): Label Studio streams each clip, so Garage stays private.
   * Label Studio checks the key reads the bucket; a key that cannot is a 500, not a 400.
   */
  private static Map<String, Object> s3(long project, S3Source source) {
    return Map.of(
        "project", project,
        "title", source.title(),
        "bucket", source.bucket(),
        "presign", false,
        "s3_endpoint", source.endpoint().toString(),
        "region_name", source.region(),
        "aws_access_key_id", source.keyId(),
        "aws_secret_access_key", source.secret());
  }

  public List<Webhook> webhooks(long project) {
    return http.get()
        .uri("/api/webhooks?project={project}", project)
        .retrieve()
        .body(new ParameterizedTypeReference<>() {});
  }

  /**
   * Label Studio resolves the URL's host here: an unknown host is a 500. Delivery is synchronous in
   * the annotator's request, at most once (docs/spikes/label-studio/api.md).
   */
  public Webhook createWebhook(long project, URI url, Map<String, String> headers) {
    return http.post()
        .uri("/api/webhooks")
        .body(webhook(project, url, headers))
        .retrieve()
        .body(Webhook.class);
  }

  /** PUT, the whole definition: a PATCH without {@code actions} clears them. */
  public Webhook replaceWebhook(long id, long project, URI url, Map<String, String> headers) {
    return http.put()
        .uri("/api/webhooks/{id}", id)
        .body(webhook(project, url, headers))
        .retrieve()
        .body(Webhook.class);
  }

  private static Map<String, Object> webhook(long project, URI url, Map<String, String> headers) {
    return Map.of(
        "project",
        project,
        "url",
        url.toString(),
        "send_payload",
        true,
        "send_for_all_actions",
        false,
        "headers",
        headers,
        "is_active",
        true,
        "actions",
        WEBHOOK_ACTIONS);
  }
}
