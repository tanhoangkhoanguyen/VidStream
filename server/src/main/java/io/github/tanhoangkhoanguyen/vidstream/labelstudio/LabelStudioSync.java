package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetCreated;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Brings up datasets' Label Studio, sets each up and keeps its project ID, on one background
 * thread: at startup every active dataset, when a dataset is created, and every minute the ones
 * that failed (an instance still starting). Idle otherwise.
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
  private final BlockingQueue<String> created = new LinkedBlockingQueue<>();

  @Autowired
  LabelStudioSync(JdbcClient jdbc, Instances instances, LabelStudioSetup setup) {
    this(
        jdbc,
        (dataset, stored) -> {
          instances.request(dataset);
          return setup.ensure(dataset, stored);
        },
        RETRY);
  }

  LabelStudioSync(JdbcClient jdbc, Setup setup, Duration retry) {
    this.jdbc = jdbc;
    this.setup = setup;
    this.retry = retry;
  }

  @EventListener(ApplicationReadyEvent.class)
  void start() {
    Thread.ofVirtual().name("label-studio-sync").start(this::run);
  }

  /** After the commit: the sync, on its own connection, must see the dataset. */
  @TransactionalEventListener
  void onCreated(DatasetCreated event) {
    created.add(event.name());
  }

  void run() {
    List<String> pending =
        jdbc.sql("SELECT name FROM datasets WHERE active ORDER BY name").query(String.class).list();
    try {
      while (true) {
        var failed = sync(pending);
        var next = failed.isEmpty() ? created.take() : created.poll(retry.toMillis(), MILLISECONDS);
        pending = new ArrayList<>(failed);
        if (next != null) pending.add(next);
        created.drainTo(pending);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** The datasets that failed. */
  List<String> sync(List<String> datasets) {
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
