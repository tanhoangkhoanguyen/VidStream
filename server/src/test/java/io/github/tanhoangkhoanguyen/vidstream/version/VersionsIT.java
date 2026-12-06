package io.github.tanhoangkhoanguyen.vidstream.version;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// Versions made at once each commit on their own: no test transaction around them.
@JdbcTest(properties = "vidstream.role=web")
@Import({PostgresTestConfig.class, Versions.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class VersionsIT {

  @Autowired JdbcClient jdbc;
  @Autowired Versions versions;
  long user;

  long insert(String sql, Object... params) {
    return jdbc.sql(sql + " RETURNING id").params(params).query(Long.class).single();
  }

  /** A unit of the video, labeled "Reacting" by the user. */
  long labeled(long dataset, long video, int clip, String keep, String segments) {
    var unit =
        insert(
            "INSERT INTO units (video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
                + " object_key) VALUES (?, ?, ?, ?, ?, 'k')",
            video,
            clip,
            clip,
            clip * 12_000L,
            (clip + 1) * 12_000L);
    var window = keep == null ? new Long[] {null, null} : new Long[] {2_000L, 9_000L};
    jdbc.sql(
            "INSERT INTO annotations (dataset_id, ls_annotation_id, unit_id, user_id, clip_class,"
                + " segments, keep_start_ms, keep_end_ms, ls_result, updated_at)"
                + " VALUES (?, ?, ?, ?, 'Reacting', ?::jsonb, ?, ?, '[]', now())")
        .params(dataset, unit, unit, user, segments, window[0], window[1])
        .update();
    return unit;
  }

  @BeforeEach
  void setUp() {
    user = insert("INSERT INTO users (box_user_id, login) VALUES ('42', 'a@b.edu')");
    var dataset =
        insert(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds, fps,"
                + " chunk_clips) VALUES ('a', '1', 12, 5, 30, 50)");
    var video =
        insert(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
                + " VALUES (?, '1', 'aa', 1, 'IMPORTED')",
            dataset);
    var first =
        labeled(
            dataset,
            video,
            0,
            "keep",
            "[{\"label\": \"Wave\", \"start_ms\": 1000, \"end_ms\": 3000}]");
    var second = labeled(dataset, video, 1, null, "[]");
    var merge =
        insert(
            "INSERT INTO merges (dataset_id, kind, created_by) VALUES (?, 'CLASS', ?)",
            dataset,
            user);
    jdbc.sql("INSERT INTO merge_units VALUES (?, ?), (?, ?)")
        .params(merge, first, merge, second)
        .update();
  }

  @AfterEach
  void cleanUp() {
    for (var table :
        List.of(
            "dataset_versions", "merges", "annotations", "units", "videos", "datasets", "users")) {
      jdbc.sql("DELETE FROM " + table).update();
    }
  }

  record Stored(String sha256, byte[] data, String manifestSha256, int samples, int skipped) {}

  Stored stored(int version) {
    return jdbc.sql(
            "SELECT data_sha256, data, manifest ->> 'data_sha256',"
                + " (manifest ->> 'samples')::int, (manifest ->> 'skipped_merges')::int"
                + " FROM dataset_versions WHERE version = ?")
        .param(version)
        .query((rs, n) ->
            new Stored(
                rs.getString(1), rs.getBytes(2), rs.getString(3), rs.getInt(4), rs.getInt(5)))
        .single();
  }

  static byte[] gunzip(byte[] gzipped) throws IOException {
    try (var in = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
      return in.readAllBytes();
    }
  }

  @Test
  void sameLabelsMakeTheSameDataWhichTheManifestDescribes() throws Exception {
    assertThat(versions.create("a", "42")).isOne();
    assertThat(versions.create("a", "42")).isEqualTo(2);

    var first = stored(1);
    var data = gunzip(first.data());
    assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)))
        .isEqualTo(first.sha256())
        .isEqualTo(first.manifestSha256())
        .isEqualTo(stored(2).sha256());
    assertThat(first.samples()).isEqualTo(3);
    assertThat(first.skipped()).isZero();
    // The first unit; then the merge, right after it; then the second unit.
    assertThat(new String(data).lines().findFirst())
        .contains(
            "{\"ranges\":[{\"box_file_id\":\"1\",\"sha1\":\"aa\",\"start_ms\":2000,\"end_ms\":9000}],"
                + "\"segments\":[{\"box_file_id\":\"1\",\"label\":\"Wave\",\"start_ms\":2000,"
                + "\"end_ms\":3000}],\"clip_class\":\"Reacting\",\"annotators\":["
                + user
                + "]}");
  }

  @Test
  void membersListVersionsAndReadTheirDataAndManifest() throws Exception {
    versions.create("a", "42");

    assertThat(versions.list("a"))
        .singleElement()
        .satisfies(v -> {
          assertThat(v.samples()).isEqualTo(3);
          assertThat(v.createdBy()).isEqualTo("a@b.edu");
          assertThat(v.sha256()).isEqualTo(stored(1).sha256());
        });
    var data = versions.data("a", 1).orElseThrow();
    assertThat(gunzip(data.gzipped())).hasSize((int) data.size());
    assertThat(versions.manifest("a", 1))
        .hasValueSatisfying(m -> assertThat(m).contains("\"version\": 1"));
    assertThat(versions.data("a", 2)).isEmpty();
    assertThat(versions.manifest("b", 1)).isEmpty();
  }

  @Test
  void versionsMadeAtOnceAreGapFree() throws Exception {
    try (var pool = Executors.newFixedThreadPool(4)) {
      var made =
          IntStream.range(0, 4)
              .mapToObj(i -> pool.submit(() -> versions.create("a", "42")))
              .toList();
      var numbers = new java.util.ArrayList<Integer>();
      for (var version : made) numbers.add(version.get());
      assertThat(numbers).containsExactlyInAnyOrder(1, 2, 3, 4);
    }
  }
}
