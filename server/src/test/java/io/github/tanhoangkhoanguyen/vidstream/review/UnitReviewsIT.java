package io.github.tanhoangkhoanguyen.vidstream.review;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@JdbcTest(properties = "vidstream.role=web")
@Import(PostgresTestConfig.class)
class UnitReviewsIT {

  @Autowired JdbcClient jdbc;
  long dataset;
  long unit;
  long a;
  long b;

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
    unit =
        insert(
            "INSERT INTO units (video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
                + " object_key) VALUES (?, 0, 0, 0, 12000, 'k')",
            video);
    a = insert("INSERT INTO users (box_user_id, login) VALUES ('1', 'a@b.edu')");
    b = insert("INSERT INTO users (box_user_id, login) VALUES ('2', 'b@b.edu')");
  }

  /** Label Studio's annotation {@code lsId}, saved {@code minute} minutes past 16:00. */
  long annotation(long lsId, Long user, int minute, String invalidReason) {
    return insert(
        "INSERT INTO annotations (dataset_id, ls_annotation_id, unit_id, user_id, clip_class,"
            + " invalid_reason, ls_result, updated_at)"
            + " VALUES (?, ?, ?, ?, 'Reacting', ?, '[]',"
            + " '2026-12-05 16:00Z'::timestamptz + ?::interval)",
        dataset,
        lsId,
        unit,
        user,
        invalidReason,
        minute + " minutes");
  }

  String review() {
    return jdbc.sql(
            "SELECT concat_ws(' ', status, final_annotation_id, annotators) FROM unit_reviews"
                + " WHERE unit_id = ?")
        .param(unit)
        .query(String.class)
        .single();
  }

  @Test
  void anUnlabeledUnitAwaits() {
    assertThat(review()).isEqualTo("AWAITING {}");
  }

  @Test
  void theLatestValidAnnotationIsFinalAndEveryAnnotatorCounts() {
    annotation(1, a, 0, null);
    var latest = annotation(2, b, 5, null);
    // Newer, but invalid; and by a Label Studio user VidStream does not know.
    annotation(3, null, 9, "more than one Keep");

    assertThat(review()).isEqualTo("LABELED %d {%d,%d}".formatted(latest, a, b));
  }

  @Test
  void deletingTheFinalFallsBackToTheOneBefore() {
    var first = annotation(1, a, 0, null);
    annotation(2, a, 5, null);

    jdbc.sql("DELETE FROM annotations WHERE ls_annotation_id = 2").update();
    assertThat(review()).isEqualTo("LABELED %d {%d}".formatted(first, a));
    jdbc.sql("DELETE FROM annotations").update();
    assertThat(review()).isEqualTo("AWAITING {}");
  }
}
