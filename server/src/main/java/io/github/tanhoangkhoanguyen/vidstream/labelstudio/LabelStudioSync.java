package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.OptionalLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sets up every active dataset's Label Studio once the web is up (after {@code DatasetSync}), and
 * keeps its project ID. In the background: an instance still starting is retried until it is set
 * up.
 */
@Component
@Profile("web")
public class LabelStudioSync {

  private static final Logger log = LoggerFactory.getLogger(LabelStudioSync.class);

  static final Duration RETRY = Duration.ofMinutes(1);

  interface Setup {
    long ensure(String dataset, OptionalLong stored);
  }

  private final JdbcClient jdbc;
  private final Setup setup;
  private final Duration retry;

  @Autowired
  LabelStudioSync(JdbcClient jdbc, LabelStudioSetup setup) {
    this(jdbc, setup::ensure, RETRY);
  }

  LabelStudioSync(JdbcClient jdbc, Setup setup, Duration retry) {
    this.jdbc = jdbc;
    this.setup = setup;
    this.retry = retry;
  }

  @EventListener(ApplicationReadyEvent.class)
  void start() {
    Thread.ofVirtual().name("label-studio-sync").start(this::syncAll);
  }

  /** Until every dataset is set up; each retry only the ones that failed. */
  void syncAll() {
    var pending =
        jdbc.sql("SELECT name FROM datasets WHERE active ORDER BY name").query(String.class).list();
    while (!(pending = sync(pending)).isEmpty()) {
      try {
        Thread.sleep(retry);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
    }
  }

  /** The datasets that failed. */
  private List<String> sync(List<String> datasets) {
    var stored = new HashMap<String, Long>();
    jdbc.sql("SELECT name, ls_project_id FROM datasets WHERE ls_project_id IS NOT NULL")
        .query(rs -> {
          stored.put(rs.getString(1), rs.getLong(2));
        });
    var failed = new ArrayList<String>();
    for (var name : datasets) {
      var known = stored.get(name);
      try {
        long project =
            setup.ensure(name, known == null ? OptionalLong.empty() : OptionalLong.of(known));
        if (known == null || known != project) {
          jdbc.sql("UPDATE datasets SET ls_project_id = ? WHERE name = ?")
              .params(project, name)
              .update();
          log.info("Dataset {}: Label Studio project {}", name, project);
        }
      } catch (RuntimeException e) {
        log.warn("Dataset {}: Label Studio setup failed, retrying in {}", name, retry, e);
        failed.add(name);
      }
    }
    return failed;
  }
}
