package io.github.tanhoangkhoanguyen.vidstream.video;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.version.Versions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Dataset "a": an imported video of two units (clips of 4 and 6 bytes), one still clipping (5). */
@JdbcTest(properties = "vidstream.role=web")
@Import({PostgresTestConfig.class, ClipRetention.class, Versions.class})
class ClipRetentionIT {

  @Autowired JdbcClient jdbc;
  @Autowired ClipRetention retention;
  @Autowired Versions versions;
  long dataset;
  long user;
  long first;
  long second;

  long insert(String sql, Object... params) {
    return jdbc.sql(sql + " RETURNING id").params(params).query(Long.class).single();
  }

  void clip(long video, int index, int size) {
    jdbc.sql(
            "INSERT INTO clips (video_id, clip_index, start_ms, end_ms, object_key, sha256,"
                + " size_bytes) VALUES (?, ?, ?, ?, 'k', 'ab', ?)")
        .params(video, index, index * 12_000L, (index + 1) * 12_000L, size)
        .update();
  }

  long unit(long video, int index) {
    return insert(
        "INSERT INTO units (video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
            + " object_key) VALUES (?, ?, ?, ?, ?, 'k')",
        video,
        index,
        index,
        index * 12_000L,
        (index + 1) * 12_000L);
  }

  void label(long unit) {
    jdbc.sql(
            "INSERT INTO annotations (dataset_id, ls_annotation_id, unit_id, user_id, clip_class,"
                + " segments, ls_result, updated_at) VALUES (?, ?, ?, ?, 'Reacting', '[]', '[]',"
                + " now())")
        .params(dataset, unit, unit, user)
        .update();
  }

  @BeforeEach
  void setUp() {
    user = insert("INSERT INTO users (box_user_id, login) VALUES ('42', 'a@b.edu')");
    dataset =
        insert(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds, fps,"
                + " chunk_clips) VALUES ('a', '1', 12, 5, 30, 50)");
    var imported =
        insert(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
                + " VALUES (?, '1', 'aa', 1, 'IMPORTED')",
            dataset);
    var clipping =
        insert(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
                + " VALUES (?, '2', 'bb', 1, 'CLIPPING')",
            dataset);
    clip(imported, 0, 4);
    clip(imported, 1, 6);
    clip(clipping, 0, 5);
    first = unit(imported, 0);
    second = unit(imported, 1);
  }

  long storedBytes() {
    return jdbc.sql("SELECT stored_bytes FROM datasets WHERE id = ?")
        .param(dataset)
        .query(Long.class)
        .single();
  }

  @Test
  void aVideoNotFullyLabeledKeepsItsClips() {
    label(first);

    assertThat(retention.free()).isZero();
    assertThat(storedBytes()).isEqualTo(15);
  }

  @Test
  void aFullyLabeledVideoFreesItsClipsAndStillMakesItsSamples() {
    label(first);
    label(second);

    assertThat(retention.free()).isEqualTo(2);
    assertThat(storedBytes()).isEqualTo(5);
    assertThat(retention.free()).isZero();
    assertThat(versions.create("a", "42")).isOne();
    assertThat(versions.list("a").getFirst().samples()).isEqualTo(2);
  }
}
