package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static com.github.tomakehurst.wiremock.client.WireMock.badRequest;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Against Label Studio 1.23.2's recorded responses. */
class LabelStudioClientTest {

  // No h2c: the JDK client's plain-HTTP upgrade breaks WireMock.
  @RegisterExtension
  static WireMockExtension ls =
      WireMockExtension.newInstance()
          .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
          .build();

  static final String SETTINGS = "{\"title\": \"music-2026\", \"maximum_annotations\": 1}";

  static final LabelStudioClient.S3Source SOURCE =
      new LabelStudioClient.S3Source(
          "clips", "clips-music-2026", URI.create("http://s3.internal:3900"), "garage", "GK1", "s");

  static final String S3 =
      """
      {"project": 1, "title": "clips", "bucket": "clips-music-2026", "presign": false,
       "s3_endpoint": "http://s3.internal:3900", "region_name": "garage",
       "aws_access_key_id": "GK1", "aws_secret_access_key": "s"}
      """;

  static final URI HOOK = URI.create("http://hooks.internal:8080/internal/webhooks/label-studio/m");

  static final String WEBHOOK =
      """
      {"project": 1, "url": "http://hooks.internal:8080/internal/webhooks/label-studio/m",
       "send_payload": true, "send_for_all_actions": false,
       "headers": {"X-Vidstream-Secret": "s"}, "is_active": true,
       "actions": ["ANNOTATION_CREATED", "ANNOTATION_UPDATED", "ANNOTATIONS_DELETED"]}
      """;

  final LabelStudioClient client =
      new LabelStudioClient(RestClient.builder(), URI.create(ls.baseUrl()), "admin-token");

  @Test
  void findsTheProjectWithExactlyThatTitle() {
    ls.stubFor(
        get(urlPathEqualTo("/api/projects"))
            .withHeader("Authorization", equalTo("Token admin-token"))
            .withQueryParam("title", equalTo("music-2026"))
            .willReturn(okJson(Fixtures.read("label-studio/projects.json"))));
    ls.stubFor(
        get(urlPathEqualTo("/api/projects"))
            .withQueryParam("title", equalTo("music"))
            .willReturn(okJson(Fixtures.read("label-studio/projects.json"))));

    var project = client.project("music-2026").orElseThrow();

    assertThat(project.id()).isEqualTo(1);
    assertThat(project.labelConfig()).startsWith("<View>");
    assertThat(project.maximumAnnotations()).isEqualTo(1);
    assertThat(client.project("music")).isEmpty(); // Label Studio's filter matched part of it.
  }

  @Test
  void createsAProjectLabeledOncePerTask() {
    ls.stubFor(
        post("/api/projects")
            .withRequestBody(
                equalToJson(
                    "{\"title\": \"music-2026\", \"label_config\": \"<View/>\","
                        + " \"maximum_annotations\": 1}"))
            .willReturn(okJson(Fixtures.read("label-studio/project.json")).withStatus(201)));

    assertThat(client.createProject("music-2026", "<View/>").id()).isEqualTo(1);
  }

  /** Not the label config: annotators edit it. */
  @Test
  void updatesTheProject() {
    ls.stubFor(
        patch(urlPathEqualTo("/api/projects/1"))
            .withRequestBody(equalToJson(SETTINGS))
            .willReturn(okJson(Fixtures.read("label-studio/project.json"))));

    assertThat(client.updateProject(1, "music-2026").title()).isEqualTo("music-2026");
  }

  /** Label Studio's uwsgi reads a chunked body as empty. */
  @Test
  void bodiesHaveALength() {
    ls.stubFor(
        patch(urlPathEqualTo("/api/projects/1"))
            .willReturn(okJson(Fixtures.read("label-studio/project.json"))));

    client.updateProject(1, "music-2026");

    ls.verify(
        patchRequestedFor(urlPathEqualTo("/api/projects/1"))
            .withHeader("Content-Length", matching("[1-9][0-9]*"))
            .withoutHeader("Transfer-Encoding"));
  }

  @Test
  void listsTheProjectsS3Storages() {
    ls.stubFor(
        get(urlPathEqualTo("/api/storages/s3"))
            .withQueryParam("project", equalTo("1"))
            .willReturn(okJson(Fixtures.read("label-studio/s3-storages.json"))));

    assertThat(client.s3Storages(1))
        .containsExactly(new LabelStudioClient.S3Storage(1, "clips", "clips-music-2026"));
  }

  @Test
  void createsAndUpdatesAnS3StorageInProxyMode() {
    var stored = okJson(Fixtures.read("label-studio/s3-storage.json"));
    ls.stubFor(post("/api/storages/s3").withRequestBody(equalToJson(S3)).willReturn(stored));
    ls.stubFor(
        patch(urlPathEqualTo("/api/storages/s3/1"))
            .withRequestBody(equalToJson(S3))
            .willReturn(stored));

    assertThat(client.createS3Storage(1, SOURCE).id()).isEqualTo(1);
    assertThat(client.updateS3Storage(1, 1, SOURCE).bucket()).isEqualTo("clips-music-2026");
  }

  @Test
  void listsTheProjectsWebhooks() {
    ls.stubFor(
        get(urlPathEqualTo("/api/webhooks"))
            .withQueryParam("project", equalTo("1"))
            .willReturn(okJson(Fixtures.read("label-studio/webhooks.json"))));

    var webhook = client.webhooks(1).getFirst();

    assertThat(webhook.project()).isEqualTo(1);
    assertThat(webhook.actions()).hasSize(3);
  }

  @Test
  void createsAndReplacesTheWholeWebhook() {
    var stored = okJson(Fixtures.read("label-studio/webhook.json"));
    ls.stubFor(post("/api/webhooks").withRequestBody(equalToJson(WEBHOOK)).willReturn(stored));
    ls.stubFor(
        put(urlPathEqualTo("/api/webhooks/1"))
            .withRequestBody(equalToJson(WEBHOOK))
            .willReturn(stored));
    var secret = Map.of("X-Vidstream-Secret", "s");

    assertThat(client.createWebhook(1, HOOK, secret).id()).isEqualTo(1);
    assertThat(client.replaceWebhook(1, 1, HOOK, secret).id()).isEqualTo(1);
  }

  @Test
  void importsTasksInOneRequest() {
    ls.stubFor(
        post("/api/projects/1/import")
            .withRequestBody(
                equalToJson(
                    """
                    [{"video": "s3://clips-music-2026/7/00000-3-1.mp4", "unit_id": 11,
                      "video_id": 7, "unit_start_ms": 0, "unit_end_ms": 10000, "fps": 30}]
                    """))
            .willReturn(okJson(Fixtures.read("label-studio/import.json")).withStatus(201)));
    var task =
        new LabelStudioClient.NewTask("s3://clips-music-2026/7/00000-3-1.mp4", 11, 7, 0, 10000, 30);

    assertThat(client.importTasks(1, List.of(task))).isEqualTo(1);
  }

  @Test
  void listsOnlyTheVideosTasks() {
    ls.stubFor(
        get(urlPathEqualTo("/api/tasks"))
            .withQueryParam("project", equalTo("1"))
            .withQueryParam("query", containing("\"filter:tasks:data.video_id\""))
            .withQueryParam("query", containing("\"value\": 7}"))
            .withQueryParam("include", equalTo("id,data"))
            .withQueryParam("page", equalTo("1"))
            .willReturn(okJson(Fixtures.read("label-studio/tasks.json"))));

    assertThat(client.tasksOfVideo(1, 7))
        .extracting(t -> t.id() + ":" + t.data().unitId() + ":" + t.data().videoId())
        .containsExactly("1:11:7", "2:12:7");
  }

  @Test
  void listsTheTasksUpdatedSinceWithTheirAnnotations() {
    ls.stubFor(
        get(urlPathEqualTo("/api/tasks"))
            .withQueryParam("project", equalTo("1"))
            .withQueryParam("query", containing("\"filter:tasks:updated_at\""))
            .withQueryParam("query", containing("\"value\": \"2026-12-05T06:29:54.000123Z\""))
            .withQueryParam("fields", equalTo("all"))
            .withQueryParam("page", equalTo("1"))
            .willReturn(okJson(Fixtures.read("label-studio/tasks-updated.json"))));

    var tasks = new ArrayList<LabelStudioClient.TaskAnnotations>();
    client.tasksUpdatedSince(1, Instant.parse("2026-12-05T06:29:54.000123Z"), tasks::add);

    assertThat(tasks)
        .singleElement()
        .satisfies(t -> {
          assertThat(t.data().path("unit_id").asLong()).isEqualTo(11);
          assertThat(t.annotations()).extracting(a -> a.path("id").asLong()).containsExactly(1L);
          assertThat(t.updatedAt()).isEqualTo(Instant.parse("2026-12-05T06:29:56.383484Z"));
        });
  }

  @Test
  void listsTheUsers() {
    ls.stubFor(get("/api/users").willReturn(okJson(Fixtures.read("label-studio/users.json"))));

    assertThat(client.users())
        .containsExactly(
            new LabelStudioClient.User(1, "admin@vidstream.internal"),
            new LabelStudioClient.User(2, "annotator@example.edu"));
  }

  @Test
  void rejectedConfigKeepsLabelStudiosReason() {
    ls.stubFor(
        post("/api/projects")
            .willReturn(
                badRequest()
                    .withHeader("Content-Type", "application/json")
                    .withBody(Fixtures.read("label-studio/error-400.json"))));

    assertThatThrownBy(() -> client.createProject("music-2026", "<View><Broken"))
        .isInstanceOf(HttpClientErrorException.BadRequest.class)
        .hasMessageContaining("Couldn't find end of Start Tag Broken");
  }
}
