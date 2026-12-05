package io.github.tanhoangkhoanguyen.vidstream.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.TaskAnnotations;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@JdbcTest(properties = "vidstream.role=web")
@Import({PostgresTestConfig.class, AnnotationEvents.class})
class AnnotationEventsIT {

  static final JsonMapper JSON = new JsonMapper();

  @Autowired JdbcClient jdbc;
  @Autowired AnnotationEvents events;
  long dataset;
  long unit;
  long user;

  long insert(String sql, Object... params) {
    return jdbc.sql(sql + " RETURNING id").params(params).query(Long.class).single();
  }

  @BeforeEach
  void setUp() {
    dataset =
        insert(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds, fps,"
                + " chunk_clips) VALUES ('a', '1', 12, 5, 30, 50)");
    var video =
        insert(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
                + " VALUES (?, '1', 'aa', 1, 'IMPORTED')",
            dataset);
    // The video's 3rd clip.
    unit =
        insert(
            "INSERT INTO units (video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
                + " object_key) VALUES (?, 2, 2, 24000, 36000, 'k')",
            video);
    user = insert("INSERT INTO users (box_user_id, login) VALUES ('42', 'a@b.edu')");
  }

  /** The created fixture (annotation 1, by Label Studio user 1), on our unit. */
  ObjectNode created(String updatedAt, String clipClass) {
    var payload = (ObjectNode) JSON.readTree(Fixtures.read("label-studio/webhook-created.json"));
    ((ObjectNode) payload.at("/task/data")).put("unit_id", unit);
    var annotation = (ObjectNode) payload.path("annotation");
    annotation.put("updated_at", updatedAt);
    ((ObjectNode) annotation.at("/result/2/value")).putArray("choices").add(clipClass);
    return payload;
  }

  void apply(ObjectNode payload) {
    events.apply(dataset, payload, lsUser -> lsUser == 1 ? user : null);
  }

  String stored() {
    return jdbc.sql(
            "SELECT concat_ws(' ', user_id = ?, clip_class, segments, keep_start_ms, keep_end_ms,"
                + " invalid_reason) FROM annotations")
        .param(user)
        .query(String.class)
        .single();
  }

  @Test
  void anAnnotationIsStoredInVideoTimes() {
    apply(created("2026-11-12T16:18:07Z", "Reacting"));

    assertThat(stored())
        .isEqualTo(
            "t Reacting [{\"label\": \"Hand movement\", \"end_ms\": 26000, \"start_ms\": 25000}]"
                + " 24100 24600");
  }

  @Test
  void theLatestWinsWhateverTheOrder() {
    apply(created("2026-11-12T16:18:07Z", "Reacting"));
    apply(created("2026-11-12T16:20:00Z", "Not reacting"));
    // A late or repeated delivery.
    apply(created("2026-11-12T16:18:07Z", "Reacting"));
    apply(created("2026-11-12T16:20:00Z", "Not reacting"));

    assertThat(stored()).startsWith("t Not reacting ");
  }

  @Test
  void deletedIsDeleted() {
    apply(created("2026-11-12T16:18:07Z", "Reacting"));
    apply(
        (ObjectNode)
            JSON.readTree("{\"action\": \"ANNOTATIONS_DELETED\", \"annotations\": [{\"id\": 1}]}"));

    assertThat(jdbc.sql("SELECT count(*) FROM annotations").query(Long.class).single()).isZero();
  }

  @Test
  void aTaskReplacesItsUnitsAnnotationsButNotNewerOnes() {
    var payload = created("2026-11-12T16:20:00Z", "Reacting");
    // Missed by webhooks: annotation 1 made; annotation 2 deleted. 3: after the read.
    for (var stored : List.of("2 2026-11-12T16:00:00Z", "3 2026-11-12T16:30:00Z")) {
      jdbc.sql(
              "INSERT INTO annotations (dataset_id, ls_annotation_id, unit_id, clip_class,"
                  + " ls_result, updated_at) VALUES (?, ?, ?, 'Reacting', '[]', ?::timestamptz)")
          .params(dataset, Long.parseLong(stored.split(" ")[0]), unit, stored.split(" ")[1])
          .update();
    }
    var task =
        new TaskAnnotations(
            1,
            payload.at("/task/data"),
            List.of(payload.path("annotation")),
            Instant.parse("2026-11-12T16:20:01Z"));

    assertThat(events.applyTask(dataset, task, lsUser -> null)).isEqualTo(2);
    assertThat(
            jdbc.sql("SELECT ls_annotation_id FROM annotations ORDER BY 1")
                .query(Long.class)
                .list())
        .containsExactly(1L, 3L);
    assertThat(events.applyTask(dataset, task, lsUser -> null)).isZero();
  }

  @Test
  void anotherDatasetsUnitIsRefused() {
    var payload = created("2026-11-12T16:18:07Z", "Reacting");

    assertThatThrownBy(() -> events.apply(dataset + 1, payload, lsUser -> null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
