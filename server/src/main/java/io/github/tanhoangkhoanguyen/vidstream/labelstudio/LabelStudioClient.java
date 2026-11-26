package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.tanhoangkhoanguyen.vidstream.http.Http;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
}
