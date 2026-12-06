package io.github.tanhoangkhoanguyen.vidstream.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.TaskAnnotations;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.User;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudios;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@JdbcTest(properties = "vidstream.role=web")
@Import({PostgresTestConfig.class, AnnotationEvents.class, Annotators.class})
class AnnotationReconcileIT {

  static final JsonMapper JSON = new JsonMapper();
  static final Instant CHANGED = Instant.parse("2026-11-12T16:20:00Z");

  @Autowired JdbcClient jdbc;
  @Autowired AnnotationEvents events;
  @Autowired Annotators annotators;
  final LabelStudios labelStudios = mock(LabelStudios.class);
  final LabelStudioClient ls = mock(LabelStudioClient.class);
  AnnotationReconcile reconcile;
  long unit;

  long insert(String sql, Object... params) {
    return jdbc.sql(sql + " RETURNING id").params(params).query(Long.class).single();
  }

  @BeforeEach
  void setUp() {
    reconcile = new AnnotationReconcile(jdbc, events, labelStudios, annotators);
    given(ls.users()).willReturn(List.of(new User(1, "admin@vidstream.internal")));
    var dataset =
        insert(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds, fps,"
                + " chunk_clips, ls_project_id) VALUES ('a', '1', 12, 5, 30, 50, 7)");
    var video =
        insert(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
                + " VALUES (?, '1', 'aa', 1, 'IMPORTED')",
            dataset);
    unit =
        insert(
            "INSERT INTO units (video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
                + " object_key) VALUES (?, 2, 2, 24000, 36000, 'k')",
            video);
  }

  /** The created fixture's task (annotation 1), on a unit: ours, or not. */
  TaskAnnotations task(long id, long unitId) {
    var payload = (ObjectNode) JSON.readTree(Fixtures.read("label-studio/webhook-created.json"));
    ((ObjectNode) payload.at("/task/data")).put("unit_id", unitId);
    return new TaskAnnotations(
        id, payload.at("/task/data"), List.of(payload.path("annotation")), CHANGED);
  }

  /** Label Studio's tasks changed since {@code since}. */
  void changed(Instant since, TaskAnnotations... tasks) {
    willAnswer(
            call -> {
              Consumer<TaskAnnotations> each = call.getArgument(2);
              List.of(tasks).forEach(each);
              return null;
            })
        .given(ls)
        .tasksUpdatedSince(eq(7L), eq(since), any());
  }

  String state() {
    return jdbc.sql(
            "SELECT concat_ws(' ', (SELECT count(*) FROM annotations), ls_reconciled_at AT TIME ZONE 'UTC')"
                + " FROM datasets")
        .query(String.class)
        .single();
  }

  @Test
  void whatWebhooksMissedIsAppliedAndTheCursorMoves() {
    given(labelStudios.running("a")).willReturn(Optional.of(ls));
    changed(Instant.EPOCH, task(1, unit));
    changed(CHANGED);

    reconcile.run();
    assertThat(state()).isEqualTo("1 2026-11-12 16:20:00");
    // The next pass reads from there.
    reconcile.run();
    verify(ls).tasksUpdatedSince(eq(7L), eq(CHANGED), any());
  }

  @Test
  void aTaskOnNoUnitOfTheDatasetIsSkippedAndTheRestApplied() {
    given(labelStudios.running("a")).willReturn(Optional.of(ls));
    changed(Instant.EPOCH, task(1, unit + 1), task(2, unit));

    reconcile.run();

    assertThat(state()).isEqualTo("1 2026-11-12 16:20:00");
  }

  @Test
  void aStoppedLabelStudioIsNotRead() {
    given(labelStudios.running("a")).willReturn(Optional.empty());

    reconcile.run();

    assertThat(state()).isEqualTo("0");
    verifyNoInteractions(ls);
  }
}
