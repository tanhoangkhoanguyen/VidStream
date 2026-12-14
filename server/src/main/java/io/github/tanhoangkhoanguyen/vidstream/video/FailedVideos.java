package io.github.tanhoangkhoanguyen.vidstream.video;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Retries a dataset's failed videos from the start, e.g. after a fix: their plan and jobs go, then
 * each is DISCOVERED again with a new PROBE. Clips already uploaded become orphans (OrphanClips).
 */
@Component
@Profile("web")
public class FailedVideos {

  private final JdbcClient jdbc;

  FailedVideos(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * A job of these videos still leased fails its commit (its row is gone): its attempt is void.
   *
   * @return how many videos are retried
   */
  @Transactional
  public int retry(String dataset) {
    var ids =
        jdbc.sql(
                "SELECT v.id FROM videos v JOIN datasets d ON d.id = v.dataset_id"
                    + " WHERE d.name = ? AND v.status = 'FAILED' FOR UPDATE OF v")
            .param(dataset)
            .query(Long.class)
            .list()
            .toArray(Long[]::new);
    if (ids.length == 0) return 0;
    jdbc.sql("DELETE FROM jobs WHERE type IN ('PROBE', 'CHUNK') AND video_id = ANY(?)")
        .param(ids)
        .update();
    jdbc.sql("DELETE FROM clips WHERE video_id = ANY(?)").param(ids).update();
    jdbc.sql(
            "UPDATE videos SET status = 'DISCOVERED', duration_ms = NULL, last_error = NULL"
                + " WHERE id = ANY(?)")
        .param(ids)
        .update();
    jdbc.sql(
            "INSERT INTO jobs (type, dataset_id, video_id)"
                + " SELECT 'PROBE', dataset_id, id FROM videos WHERE id = ANY(?)")
        .param(ids)
        .update();
    return ids.length;
  }
}
