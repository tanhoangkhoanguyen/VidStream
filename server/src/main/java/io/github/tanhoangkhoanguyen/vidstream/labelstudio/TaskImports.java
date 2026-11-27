package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import io.github.tanhoangkhoanguyen.vidstream.video.VideoClipped;
import java.time.Duration;
import java.util.concurrent.Semaphore;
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
 * Runs the importer on one background thread: at startup for videos left CLIPPED, when a video is
 * clipped, and every minute while an import fails (its instance down, say). Idle otherwise.
 */
@Component
@Profile("web")
public class TaskImports {

  private static final Logger log = LoggerFactory.getLogger(TaskImports.class);

  static final Duration RETRY = Duration.ofMinutes(1);

  interface Importer {
    boolean importVideo(long videoId);
  }

  private final JdbcClient jdbc;
  private final Importer importer;
  private final Duration retry;
  private final Semaphore wakeups = new Semaphore(0);

  @Autowired
  TaskImports(JdbcClient jdbc, TaskImporter importer) {
    this(jdbc, importer::importVideo, RETRY);
  }

  TaskImports(JdbcClient jdbc, Importer importer, Duration retry) {
    this.jdbc = jdbc;
    this.importer = importer;
    this.retry = retry;
  }

  @EventListener(ApplicationReadyEvent.class)
  void start() {
    Thread.ofVirtual().name("task-imports").start(this::run);
  }

  /** After the commit: the import, on its own connection, must see the video CLIPPED. */
  @TransactionalEventListener
  void onClipped(VideoClipped event) {
    wake();
  }

  void wake() {
    wakeups.release();
  }

  void run() {
    try {
      while (true) {
        if (importAll()) wakeups.tryAcquire(retry.toMillis(), MILLISECONDS);
        else wakeups.acquire();
        wakeups.drainPermits(); // The next pass serves every wake-up so far.
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** True if any import failed. */
  boolean importAll() {
    boolean failed = false;
    var videos =
        jdbc.sql("SELECT id FROM videos WHERE status = 'CLIPPED' ORDER BY id")
            .query(Long.class)
            .list();
    for (long id : videos) {
      try {
        importer.importVideo(id);
      } catch (RuntimeException e) {
        failed = true;
        log.warn("Video {}: import failed, retrying in {}", id, retry, e);
      }
    }
    return failed;
  }
}
