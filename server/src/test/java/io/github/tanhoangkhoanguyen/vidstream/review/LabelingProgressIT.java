package io.github.tanhoangkhoanguyen.vidstream.review;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.review.LabelingProgress.Progress;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@JdbcTest(properties = "vidstream.role=web")
@Import({PostgresTestConfig.class, LabelingProgress.class})
class LabelingProgressIT {

  @Autowired JdbcClient jdbc;
  @Autowired LabelingProgress progress;

  long insert(String sql, Object... params) {
    return jdbc.sql(sql + " RETURNING id").params(params).query(Long.class).single();
  }

  /** A video of a new dataset, with a unit per entry: its annotation's invalid reason, if any. */
  void dataset(String name, String... annotations) {
    var dataset =
        insert(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds, fps,"
                + " chunk_clips) VALUES (?, ?, 12, 5, 30, 50)",
            name,
            name);
    var video =
        insert(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
                + " VALUES (?, '1', 'aa', 1, 'IMPORTED')",
            dataset);
    for (int clip = 0; clip < annotations.length; clip++) {
      var unit =
          insert(
              "INSERT INTO units (video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
                  + " object_key) VALUES (?, ?, ?, 0, 12000, 'k')",
              video,
              clip,
              clip);
      if (annotations[clip] == null) continue;
      jdbc.sql(
              "INSERT INTO annotations (dataset_id, ls_annotation_id, unit_id, clip_class,"
                  + " invalid_reason, ls_result, updated_at)"
                  + " VALUES (?, ?, ?, 'Reacting', nullif(?, ''), '[]', now())")
          .params(dataset, unit, unit, annotations[clip])
          .update();
    }
  }

  @Test
  void countsTheDatasetsUnitsAndTheLabeledOnes() {
    // Labeled, unlabeled, and only an invalid annotation.
    dataset("a", "", null, "no clip class");
    dataset("b", "");

    assertThat(progress.of("a")).isEqualTo(new Progress(3, 1));
    assertThat(progress.of("a").percent()).isEqualTo(33);
    assertThat(progress.of("c")).isEqualTo(new Progress(0, 0));
    assertThat(progress.of("c").percent()).isZero();
  }
}
