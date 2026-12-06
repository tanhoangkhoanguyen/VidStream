package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.tanhoangkhoanguyen.vidstream.http.Http;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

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
   * @param endpoint as Label Studio reaches it ({@link LabelStudioProperties#s3Endpoint})
   */
  public record S3Source(
      String title, String bucket, URI endpoint, String region, String keyId, String secret) {}

  public record Webhook(long id, long project, String url, List<String> actions) {}

  /** Annotations made, changed or deleted: what the server records. */
  private static final List<String> WEBHOOK_ACTIONS =
      List.of("ANNOTATION_CREATED", "ANNOTATION_UPDATED", "ANNOTATIONS_DELETED");

  /**
   * A unit to label, as a task's data.
   *
   * @param video the clip, {@code s3://<bucket>/<key>}: the project's storage streams it
   * @param fps the dataset's, for the player's frame steps
   */
  public record NewTask(
      String video,
      @JsonProperty("unit_id") long unitId,
      @JsonProperty("video_id") long videoId,
      @JsonProperty("unit_start_ms") long unitStartMs,
      @JsonProperty("unit_end_ms") long unitEndMs,
      int fps) {}

  /** A task with the keys VidStream put in its data. */
  public record Task(long id, TaskData data) {}

  public record TaskData(
      @JsonProperty("unit_id") long unitId, @JsonProperty("video_id") long videoId) {}

  /** A task with every annotation it has now, for reconciliation (#127). */
  public record TaskAnnotations(
      long id,
      JsonNode data,
      List<JsonNode> annotations,
      @JsonProperty("updated_at") Instant updatedAt) {}

  private record Page<T>(List<T> tasks, int total) {}

  private record Imported(@JsonProperty("task_count") int taskCount) {}

  static final int PAGE_SIZE = 1000;

  // Data Manager filter: exact number match on the task's data.
  private static final String VIDEO_FILTER =
      "{\"filters\": {\"conjunction\": \"and\", \"items\": [{\"filter\":"
          + " \"filter:tasks:data.video_id\", \"operator\": \"equal\", \"type\": \"Number\","
          + " \"value\": %d}]}}";

  // A task's updated_at changes when one of its annotations is made, changed or deleted.
  private static final String UPDATED_FILTER =
      "{\"filters\": {\"conjunction\": \"and\", \"items\": [{\"filter\":"
          + " \"filter:tasks:updated_at\", \"operator\": \"greater\", \"type\": \"Datetime\","
          + " \"value\": \"%s\"}]}}";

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

  /** One request; Label Studio returns how many it made, not their IDs. */
  public int importTasks(long project, List<NewTask> tasks) {
    return http.post()
        .uri("/api/projects/{id}/import", project)
        .body(tasks)
        .retrieve()
        .body(Imported.class)
        .taskCount();
  }

  /** The video's tasks, with only their IDs and data; one request per {@link #PAGE_SIZE}. */
  public List<Task> tasksOfVideo(long project, long videoId) {
    var tasks = new ArrayList<Task>();
    pages(
        page ->
            http.get()
                .uri(
                    "/api/tasks?project={project}&query={query}&include=id,data"
                        + "&page_size={size}&page={page}",
                    project,
                    VIDEO_FILTER.formatted(videoId),
                    PAGE_SIZE,
                    page)
                .retrieve()
                .body(new ParameterizedTypeReference<Page<Task>>() {}),
        tasks::add);
    return tasks;
  }

  /**
   * The project's tasks changed after {@code since} (Label Studio's clock), with annotations, to
   * {@code each}: one page in memory at a time.
   */
  public void tasksUpdatedSince(long project, Instant since, Consumer<TaskAnnotations> each) {
    pages(
        page ->
            http.get()
                .uri(
                    "/api/tasks?project={project}&query={query}&fields=all"
                        + "&page_size={size}&page={page}",
                    project,
                    UPDATED_FILTER.formatted(since),
                    PAGE_SIZE,
                    page)
                .retrieve()
                .body(new ParameterizedTypeReference<Page<TaskAnnotations>>() {}),
        each);
  }

  private static <T> void pages(IntFunction<Page<T>> page, Consumer<T> each) {
    for (int n = 1, seen = 0; ; n++) {
      var batch = page.apply(n);
      batch.tasks().forEach(each);
      seen += batch.tasks().size();
      // A page past the last is a 404: stop at the total.
      if (batch.tasks().isEmpty() || seen >= batch.total()) return;
    }
  }

  /** A Label Studio user: the gate signs members in as their Box login (email). */
  public record User(long id, String email) {}

  /** Every user of the instance, its admin too; annotations name them by ID. */
  public List<User> users() {
    return http.get().uri("/api/users").retrieve().body(new ParameterizedTypeReference<>() {});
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
