package io.github.tanhoangkhoanguyen.vidstream.video;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@JdbcTest(properties = "vidstream.role=web")
@Import({PostgresTestConfig.class, FailedVideos.class})
class FailedVideosIT {

  @Autowired JdbcClient jdbc;
  @Autowired FailedVideos failed;

  @Test
  void aFailedVideoStartsOverAndOthersStay() {
    jdbc.sql(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds,"
                + " fps, chunk_clips) VALUES ('a', '1', 12, 5, 30, 50), ('b', '2', 12, 5, 30, 50)")
        .update();
    // In a: 10 failed on its last chunk after chunk 0 committed, 11 imported. In b: 12 failed.
    jdbc.sql(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, duration_ms, status,"
                + " last_error) SELECT d.id, v.file, v.file, 1, 30000, v.status, v.error"
                + " FROM (VALUES ('a', '10', 'FAILED', 'x'), ('a', '11', 'IMPORTED', NULL),"
                + "  ('b', '12', 'FAILED', 'x')) v (dataset, file, status, error)"
                + " JOIN datasets d ON d.name = v.dataset")
        .update();
    jdbc.sql(
            "INSERT INTO clips (video_id, clip_index, start_ms, end_ms, sha256, size_bytes,"
                + " object_key) SELECT id, 0, 0, 12000, 's', 1, 'k' FROM videos")
        .update();
    jdbc.sql(
            "INSERT INTO jobs (type, dataset_id, video_id, payload, status, attempts, last_error)"
                + " SELECT 'CHUNK', dataset_id, id, '{\"chunk\": 1}', 'FAILED', 3, 'x' FROM videos"
                + " WHERE status = 'FAILED'")
        .update();

    assertThat(failed.retry("a")).isEqualTo(1);
    assertThat(failed.retry("c")).isZero();

    assertThat(
            jdbc.sql("SELECT box_file_id || ':' || status FROM videos ORDER BY box_file_id")
                .query(String.class)
                .list())
        .containsExactly("10:DISCOVERED", "11:IMPORTED", "12:FAILED");
    assertThat(
            jdbc.sql(
                    "SELECT v.box_file_id || ':' || j.type || ':' || j.status FROM jobs j"
                        + " JOIN videos v ON v.id = j.video_id ORDER BY 1")
                .query(String.class)
                .list())
        .containsExactly("10:PROBE:PENDING", "12:CHUNK:FAILED");
    assertThat(
            jdbc.sql(
                    "SELECT v.box_file_id FROM clips c JOIN videos v ON v.id = c.video_id ORDER BY 1")
                .query(String.class)
                .list())
        .containsExactly("11", "12");
    assertThat(
            jdbc.sql(
                    "SELECT duration_ms IS NULL AND last_error IS NULL FROM videos WHERE box_file_id = '10'")
                .query(Boolean.class)
                .single())
        .isTrue();
  }
}
