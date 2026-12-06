package io.github.tanhoangkhoanguyen.vidstream.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.review.Merges.Kind;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@JdbcTest(properties = "vidstream.role=web")
@Import({PostgresTestConfig.class, Merges.class})
class MergesIT {

  @Autowired JdbcClient jdbc;
  @Autowired Merges merges;

  long insert(String sql, Object... params) {
    return jdbc.sql(sql + " RETURNING id").params(params).query(Long.class).single();
  }

  /** A unit of the dataset's video, as Label Studio task {@code task}: labeled, or not. */
  void unit(long video, int clip, long task, String clipClass) {
    var unit =
        insert(
            "INSERT INTO units (video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
                + " object_key, ls_task_id) VALUES (?, ?, ?, ?, ?, 'k', ?)",
            video,
            clip,
            clip,
            clip * 12_000L,
            (clip + 1) * 12_000L,
            task);
    if (clipClass == null) return;
    jdbc.sql(
            "INSERT INTO annotations (dataset_id, ls_annotation_id, unit_id, clip_class, ls_result,"
                + " updated_at) SELECT dataset_id, ?, ?, ?, '[]', now() FROM videos WHERE id = ?")
        .params(task, unit, clipClass, video)
        .update();
  }

  long video(String dataset) {
    var id =
        insert(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds, fps,"
                + " chunk_clips) VALUES (?, ?, 12, 5, 30, 50)",
            dataset,
            dataset);
    return insert(
        "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
            + " VALUES (?, '1', 'aa', 1, 'IMPORTED')",
        id);
  }

  @BeforeEach
  void setUp() {
    jdbc.sql("INSERT INTO users (box_user_id, login) VALUES ('42', 'a@b.edu')").update();
    var a = video("a");
    unit(a, 0, 1, "Reacting");
    unit(a, 1, 2, "Reacting");
    unit(a, 2, 3, "Unclear");
    unit(a, 3, 4, null);
    // Another Label Studio's task 5; dataset a has none.
    unit(video("b"), 0, 5, "Reacting");
  }

  long create(Kind kind, Long... tasks) {
    return merges.create("a", kind, List.of(tasks), "42");
  }

  /** The merge's kind and tasks. */
  String merged(long merge) {
    return jdbc.sql(
            "SELECT m.kind || ' ' || string_agg(u.ls_task_id::text, ',' ORDER BY u.ls_task_id)"
                + " FROM merges m JOIN merge_units mu ON mu.merge_id = m.id"
                + " JOIN units u ON u.id = mu.unit_id WHERE m.id = ? GROUP BY m.kind")
        .param(merge)
        .query(String.class)
        .single();
  }

  @Test
  void classMergesUnitsOfOneClass() {
    assertThat(merged(create(Kind.CLASS, 2L, 1L, 2L))).isEqualTo("CLASS 1,2");
  }

  @Test
  void classRefusesDifferentClasses() {
    assertThatThrownBy(() -> create(Kind.CLASS, 1L, 3L))
        .hasMessage("Clip classes differ: 1 Reacting, 3 Unclear.");
  }

  @Test
  void segmentsIgnoresClassesAndAUnitMayBeInSeveralMerges() {
    var first = create(Kind.SEGMENTS, 1L, 3L);
    var second = create(Kind.SEGMENTS, 3L, 1L);

    assertThat(List.of(merged(first), merged(second)))
        .containsExactly("SEGMENTS 1,3", "SEGMENTS 1,3");
  }

  @Test
  void refusesUnlabeledOrOtherDatasetsTasksOrFewerThanTwo() {
    assertThatThrownBy(() -> create(Kind.SEGMENTS, 1L, 4L)).hasMessage("Not labeled yet: 4.");
    assertThatThrownBy(() -> create(Kind.SEGMENTS, 1L, 5L))
        .hasMessage("Not tasks of this dataset: 5.");
    assertThatThrownBy(() -> create(Kind.SEGMENTS, 1L, 1L))
        .hasMessage("Choose at least two tasks.");
  }

  @Test
  void listsTheDatasetsMergesNewestFirstWithTasksInJoinOrder() {
    var older = create(Kind.CLASS, 2L, 1L);
    var newer = create(Kind.SEGMENTS, 3L, 1L);

    assertThat(merges.list("a"))
        .extracting(m -> m.id() + " " + m.kind() + " " + m.tasks() + " " + m.createdBy())
        .containsExactly(newer + " SEGMENTS [1, 3] a@b.edu", older + " CLASS [1, 2] a@b.edu");
    assertThat(merges.list("b")).isEmpty();
  }

  @Test
  void aMemberDeletesTheDatasetsMergeOnly() {
    var merge = create(Kind.CLASS, 1L, 2L);

    assertThat(merges.delete("b", merge)).isFalse();
    assertThat(merges.delete("a", merge)).isTrue();
    assertThat(jdbc.sql("SELECT count(*) FROM merge_units").query(Long.class).single()).isZero();
  }
}
