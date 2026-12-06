package io.github.tanhoangkhoanguyen.vidstream.review;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.TaskAnnotations;
import io.github.tanhoangkhoanguyen.vidstream.review.AnnotationParser.Unit;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.function.LongFunction;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Applies a Label Studio webhook payload to {@code annotations} (#122, #124). Idempotent: the same
 * payload twice, or an older one after a newer, changes nothing (Label Studio's updated_at).
 */
@Component
@Profile("web")
public class AnnotationEvents {

  private static final JsonMapper JSON = new JsonMapper();

  private final JdbcClient jdbc;

  AnnotationEvents(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * @param users a Label Studio user ID to VidStream's, or null if unknown
   */
  public void apply(long dataset, JsonNode payload, LongFunction<Long> users) {
    switch (payload.path("action").asString()) {
      case "ANNOTATION_CREATED", "ANNOTATION_UPDATED" ->
          upsert(dataset, payload.path("annotation"), payload.at("/task/data/unit_id"), users);
      // Its only content: the annotations' IDs.
      case "ANNOTATIONS_DELETED" -> {
        for (var annotation : payload.path("annotations")) {
          jdbc.sql("DELETE FROM annotations WHERE dataset_id = ? AND ls_annotation_id = ?")
              .params(dataset, annotation.path("id").asLong())
              .update();
        }
      }
      default -> {}
    }
  }

  /**
   * A task as Label Studio has it now (#127): its annotations upserted, the ones it no longer has
   * deleted. One stored after this read (a newer webhook's) stays.
   *
   * @return the annotations changed: what webhooks missed
   */
  @Transactional
  public int applyTask(long dataset, TaskAnnotations task, LongFunction<Long> users) {
    var unitId = task.data().path("unit_id");
    int changed = 0;
    for (var annotation : task.annotations()) {
      changed += upsert(dataset, annotation, unitId, users);
    }
    return changed
        + jdbc.sql(
                "DELETE FROM annotations WHERE dataset_id = ? AND unit_id = ?"
                    + " AND ls_annotation_id <> ALL(?) AND updated_at <= ?")
            .params(
                dataset,
                unitId.asLong(-1),
                task.annotations().stream().map(a -> a.path("id").asLong()).toArray(Long[]::new),
                OffsetDateTime.ofInstant(task.updatedAt(), ZoneOffset.UTC))
            .update();
  }

  /** The rows changed: none if the stored one is as new. */
  private int upsert(long dataset, JsonNode annotation, JsonNode unitId, LongFunction<Long> users) {
    // Only this dataset's units: task data is editable in Label Studio.
    var unit =
        jdbc.sql(
                "SELECT u.start_ms, u.end_ms, d.fps FROM units u"
                    + " JOIN videos v ON v.id = u.video_id JOIN datasets d ON d.id = v.dataset_id"
                    + " WHERE u.id = ? AND d.id = ?")
            .params(unitId.asLong(-1), dataset)
            .query((rs, n) -> new Unit(rs.getLong(1), rs.getLong(2), rs.getInt(3)))
            .optional()
            .orElseThrow(
                () -> new IllegalArgumentException("not a unit of the dataset: " + unitId));
    var parsed = AnnotationParser.parse(annotation.path("result"), unit);
    var segments =
        parsed.segments().stream()
            .map(s -> Map.of("label", s.label(), "start_ms", s.startMs(), "end_ms", s.endMs()))
            .toList();
    var keep = parsed.keep();
    return jdbc.sql(
            """
            INSERT INTO annotations (dataset_id, ls_annotation_id, unit_id, user_id, clip_class,
              segments, keep_start_ms, keep_end_ms, invalid_reason, ls_result, updated_at)
            VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?::jsonb, ?)
            ON CONFLICT (dataset_id, ls_annotation_id) DO UPDATE SET unit_id = EXCLUDED.unit_id,
              user_id = EXCLUDED.user_id, clip_class = EXCLUDED.clip_class,
              segments = EXCLUDED.segments, keep_start_ms = EXCLUDED.keep_start_ms,
              keep_end_ms = EXCLUDED.keep_end_ms, invalid_reason = EXCLUDED.invalid_reason,
              ls_result = EXCLUDED.ls_result, updated_at = EXCLUDED.updated_at
            WHERE annotations.updated_at < EXCLUDED.updated_at
            """)
        .params(
            dataset,
            annotation.path("id").asLong(),
            unitId.asLong(),
            users.apply(annotation.path("completed_by").asLong()),
            parsed.clipClass(),
            JSON.writeValueAsString(segments),
            keep == null ? null : keep.startMs(),
            keep == null ? null : keep.endMs(),
            parsed.invalidReason(),
            annotation.path("result").toString(),
            OffsetDateTime.parse(annotation.path("updated_at").asString()))
        .update();
  }
}
