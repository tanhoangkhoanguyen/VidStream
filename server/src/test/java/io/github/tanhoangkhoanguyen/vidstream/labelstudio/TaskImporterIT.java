package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

/** Video 7, units 11 and 12: the IDs in Label Studio 1.23.2's recorded tasks. */
@JdbcTest(properties = "vidstream.role=web")
@Import(PostgresTestConfig.class)
class TaskImporterIT {

  @RegisterExtension
  static WireMockExtension ls =
      WireMockExtension.newInstance()
          .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
          .build();

  @Autowired JdbcClient jdbc;
  @Autowired PlatformTransactionManager txManager;
  TaskImporter importer;

  @BeforeEach
  void setUp() {
    var props = new LabelStudioProperties(null, ls.baseUrl(), URI.create("http://s3"), null, null);
    var secrets = new InstanceSecrets("test-master-key-0123456789abcdef");
    importer =
        new TaskImporter(
            jdbc,
            new TransactionTemplate(txManager),
            new LabelStudios(RestClient.builder(), props, secrets, mock(Instances.class)));
    long dataset =
        jdbc.sql(
                "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds,"
                    + " fps, chunk_clips, ls_project_id)"
                    + " VALUES ('music-2026', '1', 10, 5, 30, 50, 1) RETURNING id")
            .query(Long.class)
            .single();
    jdbc.sql(
            "INSERT INTO videos (id, dataset_id, box_file_id, sha1, size_bytes, duration_ms,"
                + " status) OVERRIDING SYSTEM VALUE VALUES (7, ?, 'f', 's', 1, 20000, 'CLIPPED')")
        .param(dataset)
        .update();
    jdbc.sql(
            "INSERT INTO units (id, video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
                + " object_key) OVERRIDING SYSTEM VALUE"
                + " VALUES (11, 7, 0, 0, 0, 10000, '7/00000-3-1.mp4'),"
                + " (12, 7, 1, 1, 10000, 20000, '7/00001-3-1.mp4')")
        .update();
  }

  List<String> state() {
    return jdbc.sql(
            "SELECT 'unit ' || id || ': ' || coalesce(ls_task_id::text, '-') FROM units WHERE video_id = 7"
                + " UNION ALL SELECT status FROM videos WHERE id = 7 ORDER BY 1")
        .query(String.class)
        .list();
  }

  void stubTasks(String scenarioState, String fixture, String nextState) {
    ls.stubFor(
        get(urlPathEqualTo("/api/tasks"))
            .inScenario("tasks")
            .whenScenarioStateIs(scenarioState)
            .willReturn(okJson(Fixtures.read("label-studio/" + fixture)))
            .willSetStateTo(nextState));
  }

  @Test
  void importsTheMissingUnitsAndKeepsTheirTasks() {
    stubTasks(STARTED, "tasks-none.json", "imported");
    stubTasks("imported", "tasks.json", "imported");
    ls.stubFor(
        post("/api/projects/1/import")
            .willReturn(okJson(Fixtures.read("label-studio/import.json")).withStatus(201)));

    assertThat(importer.importVideo(7)).isTrue();

    ls.verify(
        postRequestedFor(urlPathEqualTo("/api/projects/1/import"))
            .withRequestBody(
                equalToJson(
                    """
                    [{"video": "s3://clips-music-2026/7/00000-3-1.mp4", "unit_id": 11,
                      "video_id": 7, "unit_start_ms": 0, "unit_end_ms": 10000, "fps": 30},
                     {"video": "s3://clips-music-2026/7/00001-3-1.mp4", "unit_id": 12,
                      "video_id": 7, "unit_start_ms": 10000, "unit_end_ms": 20000, "fps": 30}]
                    """,
                    true,
                    false)));
    assertThat(state()).containsExactly("IMPORTED", "unit 11: 1", "unit 12: 2");
  }

  @Test
  void crashAfterImportImportsNothingAgain() {
    stubTasks(STARTED, "tasks.json", STARTED);

    assertThat(importer.importVideo(7)).isTrue();

    ls.verify(0, postRequestedFor(anyUrl()));
    assertThat(state()).containsExactly("IMPORTED", "unit 11: 1", "unit 12: 2");
  }

  @Test
  void onlyAClippedVideo() {
    jdbc.sql("UPDATE videos SET status = 'IMPORTED' WHERE id = 7").update();

    assertThat(importer.importVideo(7)).isFalse();
    ls.verify(0, anyRequestedFor(anyUrl()));
  }

  @Test
  void waitsForTheProject() {
    jdbc.sql("UPDATE datasets SET ls_project_id = NULL WHERE name = 'music-2026'").update();

    assertThatIllegalStateException()
        .isThrownBy(() -> importer.importVideo(7))
        .withMessageContaining("no Label Studio project yet");
    ls.verify(0, anyRequestedFor(anyUrl()));
  }
}
