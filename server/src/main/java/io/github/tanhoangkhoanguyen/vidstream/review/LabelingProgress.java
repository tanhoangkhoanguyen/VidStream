package io.github.tanhoangkhoanguyen.vidstream.review;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** How far a dataset's labeling is (#128), from {@code unit_reviews}. */
@Component
@Profile("web")
public class LabelingProgress {

  public record Progress(long units, long labeled) {

    /** Rounded down: 100 only once every unit is labeled. */
    public long percent() {
      return units == 0 ? 0 : labeled * 100 / units;
    }
  }

  private final JdbcClient jdbc;

  LabelingProgress(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public Progress of(String dataset) {
    return jdbc.sql(
            """
            SELECT count(*) AS units, count(*) FILTER (WHERE r.status = 'LABELED') AS labeled
            FROM unit_reviews r JOIN units u ON u.id = r.unit_id
            JOIN videos v ON v.id = u.video_id JOIN datasets d ON d.id = v.dataset_id
            WHERE d.name = ?
            """)
        .param(dataset)
        .query(Progress.class)
        .single();
  }
}
