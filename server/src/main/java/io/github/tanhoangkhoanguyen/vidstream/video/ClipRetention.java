package io.github.tanhoangkhoanguyen.vidstream.video;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Frees the clips of fully labeled videos (#134): their rows drop their objects, so their bytes
 * leave the quota now and the orphan sweep deletes the objects. Labels, units and versions stay.
 */
@Component
@Profile("web")
public class ClipRetention {

  private static final Logger log = LoggerFactory.getLogger(ClipRetention.class);

  private final JdbcClient jdbc;

  ClipRetention(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /**
   * Only IMPORTED videos: one still clipping has no units yet, so none awaiting.
   *
   * @return the clips freed
   */
  public int free() {
    int freed =
        jdbc.sql(
                """
                UPDATE clips c SET object_key = NULL, sha256 = NULL, size_bytes = NULL
                FROM videos v
                WHERE v.id = c.video_id AND v.status = 'IMPORTED' AND c.object_key IS NOT NULL
                AND NOT EXISTS (
                  SELECT 1 FROM units u JOIN unit_reviews r ON r.unit_id = u.id
                  WHERE u.video_id = v.id AND r.status = 'AWAITING')
                """)
            .update();
    if (freed > 0) log.info("Clip retention: {} clips freed", freed);
    return freed;
  }
}
