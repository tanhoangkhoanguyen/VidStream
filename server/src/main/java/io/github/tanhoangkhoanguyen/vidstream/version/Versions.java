package io.github.tanhoangkhoanguyen.vidstream.version;

import io.github.tanhoangkhoanguyen.vidstream.review.Merges.Kind;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Label;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Merge;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Unit;
import io.github.tanhoangkhoanguyen.vidstream.version.Samples.Window;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Array;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes a dataset's versions (#132): its samples (#130) as {@code data.jsonl}, gzipped into {@code
 * dataset_versions} with a manifest. Nothing time-dependent is in the data: same labels, same
 * bytes.
 */
@Component
@Profile("web")
public class Versions {

  static final int FORMAT = 1;
  private static final JsonMapper JSON =
      JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
  private static final TypeReference<List<Label>> LABELS = new TypeReference<>() {};

  private record Dataset(long id, int fps, int clipSeconds) {}

  private final JdbcClient jdbc;

  Versions(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * @param boxUserId the member making it
   * @return its number: the dataset's row lock keeps them gap-free
   */
  @Transactional
  public int create(String dataset, String boxUserId) {
    var d =
        jdbc.sql("SELECT id, fps, clip_seconds FROM datasets WHERE name = ? FOR UPDATE")
            .param(dataset)
            .query(Dataset.class)
            .single();
    var result = Samples.of(labeled(d.id()), merges(d.id()));

    var gzipped = new ByteArrayOutputStream();
    var sha256 = sha256();
    long size = 0;
    // The digest and size are of data.jsonl as downloaded, before gzip.
    try (var data = new DigestOutputStream(new GZIPOutputStream(gzipped), sha256)) {
      for (var sample : result.samples()) {
        var line = JSON.writeValueAsBytes(sample);
        data.write(line);
        data.write('\n');
        size += line.length + 1;
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    var hash = HexFormat.of().formatHex(sha256.digest());

    int version =
        jdbc.sql("SELECT coalesce(max(version), 0) + 1 FROM dataset_versions WHERE dataset_id = ?")
            .param(d.id())
            .query(Integer.class)
            .single();
    long user =
        jdbc.sql("SELECT id FROM users WHERE box_user_id = ?")
            .param(boxUserId)
            .query(Long.class)
            .single();
    var now = OffsetDateTime.now(ZoneOffset.UTC);
    var manifest = new LinkedHashMap<String, Object>();
    manifest.put("format", FORMAT);
    manifest.put("dataset", dataset);
    manifest.put("version", version);
    manifest.put("fps", d.fps());
    manifest.put("clip_seconds", d.clipSeconds());
    manifest.put("samples", result.samples().size());
    manifest.put("skipped_merges", result.skippedMerges());
    manifest.put("data_sha256", hash);
    manifest.put("data_size", size);
    manifest.put("created_by", user);
    manifest.put("created_at", now.toString());
    jdbc.sql(
            """
            INSERT INTO dataset_versions (dataset_id, version, created_by, created_at,
              sample_count, data_sha256, data_size, data, manifest)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
            """)
        .params(
            d.id(),
            version,
            user,
            now,
            result.samples().size(),
            hash,
            size,
            gzipped.toByteArray(),
            JSON.writeValueAsString(manifest))
        .update();
    return version;
  }

  /** A version as members see it. */
  public record Version(
      int version, int samples, String sha256, String createdBy, OffsetDateTime createdAt) {}

  /** {@code data.jsonl} as stored: {@code size} bytes once gunzipped. */
  public record Data(long size, byte[] gzipped) {}

  /** The dataset's versions, newest first; without their data. */
  public List<Version> list(String dataset) {
    return jdbc.sql(
            """
            SELECT dv.version, dv.sample_count AS samples, dv.data_sha256 AS sha256,
              u.login AS created_by, dv.created_at
            FROM dataset_versions dv JOIN datasets d ON d.id = dv.dataset_id AND d.name = ?
            JOIN users u ON u.id = dv.created_by ORDER BY dv.version DESC
            """)
        .param(dataset)
        .query(Version.class)
        .list();
  }

  public Optional<Data> data(String dataset, int version) {
    return jdbc.sql(
            "SELECT dv.data_size, dv.data FROM dataset_versions dv"
                + " JOIN datasets d ON d.id = dv.dataset_id WHERE d.name = ? AND dv.version = ?")
        .params(dataset, version)
        .query((rs, n) -> new Data(rs.getLong(1), rs.getBytes(2)))
        .optional();
  }

  public Optional<String> manifest(String dataset, int version) {
    return jdbc.sql(
            "SELECT dv.manifest::text FROM dataset_versions dv"
                + " JOIN datasets d ON d.id = dv.dataset_id WHERE d.name = ? AND dv.version = ?")
        .params(dataset, version)
        .query(String.class)
        .optional();
  }

  /** Every labeled unit, with its final annotation. */
  private List<Unit> labeled(long dataset) {
    return jdbc.sql(
            """
            SELECT u.id, u.video_id, v.box_file_id, v.sha1, u.start_ms, u.end_ms,
              a.keep_start_ms, a.keep_end_ms, a.clip_class, a.segments::text, r.annotators
            FROM unit_reviews r JOIN units u ON u.id = r.unit_id
            JOIN videos v ON v.id = u.video_id
            JOIN annotations a ON a.id = r.final_annotation_id
            WHERE v.dataset_id = ?
            """)
        .param(dataset)
        .query((rs, n) -> {
          long keepStart = rs.getLong("keep_start_ms");
          var keep = rs.wasNull() ? null : new Window(keepStart, rs.getLong("keep_end_ms"));
          return new Unit(
              rs.getLong("id"),
              rs.getLong("video_id"),
              rs.getString("box_file_id"),
              rs.getString("sha1"),
              rs.getLong("start_ms"),
              rs.getLong("end_ms"),
              keep,
              rs.getString("clip_class"),
              JSON.readValue(rs.getString("segments"), LABELS),
              longs(rs.getArray("annotators")));
        })
        .list();
  }

  private List<Merge> merges(long dataset) {
    return jdbc.sql(
            "SELECT m.id, m.kind, array_agg(mu.unit_id) AS units FROM merges m"
                + " JOIN merge_units mu ON mu.merge_id = m.id WHERE m.dataset_id = ? GROUP BY m.id")
        .param(dataset)
        .query((rs, n) ->
            new Merge(
                rs.getLong("id"), Kind.valueOf(rs.getString("kind")), longs(rs.getArray("units"))))
        .list();
  }

  private static List<Long> longs(Array array) throws SQLException {
    return Arrays.asList((Long[]) array.getArray());
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
