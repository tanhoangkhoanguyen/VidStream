package io.github.tanhoangkhoanguyen.vidstream.review;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudios;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Catches up on what webhooks missed (#127): each running Label Studio's tasks changed since the
 * last pass, one page in memory at a time. A stopped one is not started: nothing changes in it.
 */
@Component
@Profile("web")
public class AnnotationReconcile {

  private static final Logger log = LoggerFactory.getLogger(AnnotationReconcile.class);

  private record Dataset(long id, String name, long lsProjectId, OffsetDateTime lsReconciledAt) {}

  private final JdbcClient jdbc;
  private final AnnotationEvents events;
  private final LabelStudios labelStudios;
  private final Annotators annotators;

  AnnotationReconcile(
      JdbcClient jdbc, AnnotationEvents events, LabelStudios labelStudios, Annotators annotators) {
    this.jdbc = jdbc;
    this.events = events;
    this.labelStudios = labelStudios;
    this.annotators = annotators;
  }

  /** One pass. A dataset that fails keeps its cursor: the next pass reads the same tasks. */
  public void run() {
    var datasets =
        jdbc.sql(
                "SELECT id, name, ls_project_id, ls_reconciled_at FROM datasets"
                    + " WHERE active AND ls_project_id IS NOT NULL ORDER BY id")
            .query(Dataset.class)
            .list();
    for (var dataset : datasets) {
      labelStudios
          .running(dataset.name())
          .ifPresent(ls -> {
            try {
              reconcile(dataset, ls);
            } catch (RuntimeException e) {
              log.warn("Dataset {}: reconcile failed, retrying next pass", dataset.name(), e);
            }
          });
    }
  }

  private void reconcile(Dataset dataset, LabelStudioClient ls) {
    var users = annotators.of(ls);
    var since =
        dataset.lsReconciledAt() == null ? Instant.EPOCH : dataset.lsReconciledAt().toInstant();
    var pass =
        new Object() {
          Instant latest = since;
          int tasks;
          int changed;
          int failed;
        };
    ls.tasksUpdatedSince(
        dataset.lsProjectId(),
        since,
        task -> {
          pass.tasks++;
          if (task.updatedAt().isAfter(pass.latest)) pass.latest = task.updatedAt();
          try {
            pass.changed += events.applyTask(dataset.id(), task, users::get);
          } catch (DataAccessException e) {
            throw e; // The database's, not the task's: the pass stops.
          } catch (RuntimeException e) {
            // The task's own (not one of the dataset's units): skipped until it changes again.
            pass.failed++;
            log.warn("Dataset {}: task {} skipped: {}", dataset.name(), task.id(), e.getMessage());
          }
        });
    if (pass.latest.isAfter(since)) {
      jdbc.sql("UPDATE datasets SET ls_reconciled_at = ? WHERE id = ?")
          .params(OffsetDateTime.ofInstant(pass.latest, ZoneOffset.UTC), dataset.id())
          .update();
    }
    // Webhooks missing changes is news; reading what they already applied is not.
    if (pass.changed > 0 || pass.failed > 0) {
      log.info(
          "Dataset {}: reconciled {} changed tasks, {} annotations webhooks missed, {} skipped",
          dataset.name(),
          pass.tasks,
          pass.changed,
          pass.failed);
    }
  }
}
