package io.github.tanhoangkhoanguyen.vidstream.review;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Members' merges of labeled units into one more sample (#125), chosen by Label Studio task ID.
 * Checked when made only: a later label change does not undo one. Nothing is cut here (#130).
 */
@Component
@Profile("web")
public class Merges {

  public enum Kind {
    /** The units share their clip class: the sample has it. */
    CLASS,
    /** Classes ignored: the sample has segments only. */
    SEGMENTS
  }

  /** A merge as members see it: its tasks in the order their Keep windows join. */
  public record Merge(
      long id, Kind kind, List<Long> tasks, String createdBy, OffsetDateTime createdAt) {}

  private record Chosen(long task, Long unit, Long finalAnnotationId, String clipClass) {}

  private final JdbcClient jdbc;

  Merges(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * @param boxUserId the member making it
   * @return the merge's ID
   * @throws IllegalArgumentException why it is refused, for the member
   */
  @Transactional
  public long create(String dataset, Kind kind, Collection<Long> taskIds, String boxUserId) {
    var tasks = taskIds.stream().distinct().toList();
    if (tasks.size() < 2) throw new IllegalArgumentException("Choose at least two tasks.");
    var chosen =
        jdbc.sql(
                """
                SELECT t.task, u.id AS unit, r.final_annotation_id, a.clip_class
                FROM unnest(?::bigint[]) AS t(task)
                LEFT JOIN (units u JOIN videos v ON v.id = u.video_id
                           JOIN datasets d ON d.id = v.dataset_id AND d.name = ?)
                  ON u.ls_task_id = t.task
                LEFT JOIN unit_reviews r ON r.unit_id = u.id
                LEFT JOIN annotations a ON a.id = r.final_annotation_id
                ORDER BY t.task
                """)
            .params(tasks.toArray(Long[]::new), dataset)
            .query(Chosen.class)
            .list();
    refuseIfAny("Not tasks of this dataset", chosen, c -> c.unit() == null);
    refuseIfAny("Not labeled yet", chosen, c -> c.finalAnnotationId() == null);
    // A final annotation always has a class: one without is invalid.
    if (kind == Kind.CLASS && chosen.stream().map(Chosen::clipClass).distinct().count() > 1) {
      var classes = chosen.stream().map(c -> c.task() + " " + c.clipClass()).toList();
      throw new IllegalArgumentException(
          "Clip classes differ: " + String.join(", ", classes) + ".");
    }
    long merge =
        jdbc.sql(
                "INSERT INTO merges (dataset_id, kind, created_by)"
                    + " SELECT d.id, ?, u.id FROM datasets d, users u"
                    + " WHERE d.name = ? AND u.box_user_id = ? RETURNING id")
            .params(kind.name(), dataset, boxUserId)
            .query(Long.class)
            .single();
    jdbc.sql("INSERT INTO merge_units (merge_id, unit_id) SELECT ?, unnest(?::bigint[])")
        .params(merge, chosen.stream().map(Chosen::unit).toArray(Long[]::new))
        .update();
    return merge;
  }

  /** The dataset's merges, newest first. */
  public List<Merge> list(String dataset) {
    return jdbc.sql(
            """
            SELECT m.id, m.kind, m.created_at, u.login,
              array_agg(un.ls_task_id ORDER BY un.video_id, un.start_ms) AS tasks
            FROM merges m JOIN datasets d ON d.id = m.dataset_id AND d.name = ?
            JOIN users u ON u.id = m.created_by
            JOIN merge_units mu ON mu.merge_id = m.id JOIN units un ON un.id = mu.unit_id
            GROUP BY m.id, u.login ORDER BY m.id DESC
            """)
        .param(dataset)
        .query((rs, n) ->
            new Merge(
                rs.getLong("id"),
                Kind.valueOf(rs.getString("kind")),
                Arrays.asList((Long[]) rs.getArray("tasks").getArray()),
                rs.getString("login"),
                rs.getObject("created_at", OffsetDateTime.class)))
        .list();
  }

  /** Any member may delete any of the dataset's merges. False: none such. */
  public boolean delete(String dataset, long merge) {
    return jdbc.sql(
                "DELETE FROM merges WHERE id = ?"
                    + " AND dataset_id = (SELECT id FROM datasets WHERE name = ?)")
            .params(merge, dataset)
            .update()
        > 0;
  }

  private static void refuseIfAny(String reason, List<Chosen> chosen, Predicate<Chosen> bad) {
    var tasks = chosen.stream().filter(bad).map(c -> String.valueOf(c.task())).toList();
    if (!tasks.isEmpty())
      throw new IllegalArgumentException(reason + ": " + String.join(", ", tasks) + ".");
  }
}
