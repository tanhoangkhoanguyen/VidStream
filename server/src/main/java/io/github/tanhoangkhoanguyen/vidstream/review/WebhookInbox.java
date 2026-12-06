package io.github.tanhoangkhoanguyen.vidstream.review;

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudios;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Processes the webhook inbox (#122) on one background thread: after each webhook, and every minute
 * for what failed. One event per transaction, locked (SKIP LOCKED): web nodes share the inbox. A
 * failed event stays, with its error. A stopped Label Studio is not started: its events wait for
 * its next use.
 */
@Component
@Profile("web")
public class WebhookInbox {

  private static final Logger log = LoggerFactory.getLogger(WebhookInbox.class);
  private static final JsonMapper JSON = new JsonMapper();

  static final Duration SWEEP = Duration.ofMinutes(1);

  private record Event(long id, long datasetId, String dataset, String payload, String error) {}

  private final JdbcClient jdbc;
  private final TransactionTemplate tx;
  private final AnnotationEvents events;
  private final LabelStudios labelStudios;
  private final Annotators annotators;
  private final Semaphore wakeups = new Semaphore(0);

  WebhookInbox(
      JdbcClient jdbc,
      PlatformTransactionManager txManager,
      AnnotationEvents events,
      LabelStudios labelStudios,
      Annotators annotators) {
    this.jdbc = jdbc;
    this.tx = new TransactionTemplate(txManager);
    this.events = events;
    this.labelStudios = labelStudios;
    this.annotators = annotators;
  }

  @EventListener(ApplicationReadyEvent.class)
  void start() {
    Thread.ofVirtual().name("webhook-inbox").start(this::run);
  }

  /** After a webhook is stored. */
  void wake() {
    wakeups.release();
  }

  void run() {
    try {
      while (true) {
        try {
          drain();
        } catch (RuntimeException e) {
          log.warn("Webhook inbox: a pass failed", e);
        }
        wakeups.tryAcquire(SWEEP.toMillis(), MILLISECONDS);
        wakeups.drainPermits(); // The next pass serves every wake-up so far.
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** Each pending event once, oldest first. */
  void drain() {
    // Per dataset, for this pass: Label Studio user ID to VidStream's.
    var users = new HashMap<String, Map<Long, Long>>();
    long after = 0;
    while (true) {
      var event = new AtomicReference<Event>();
      var from = after;
      try {
        tx.executeWithoutResult(s -> {
          event.set(next(from));
          var e = event.get();
          if (e == null) return;
          LongFunction<Long> user =
              lsUser -> users.computeIfAbsent(e.dataset(), this::users).get(lsUser);
          events.apply(e.datasetId(), JSON.readTree(e.payload()), user);
          jdbc.sql("UPDATE webhook_events SET processed_at = now(), error = NULL WHERE id = ?")
              .param(e.id())
              .update();
        });
      } catch (RuntimeException ex) {
        if (event.get() == null) throw ex;
        failed(event.get(), ex);
      }
      if (event.get() == null) return;
      after = event.get().id();
    }
  }

  private Event next(long after) {
    return jdbc.sql(
            "SELECT e.id, e.dataset_id, d.name AS dataset, e.payload::text, e.error"
                + " FROM webhook_events e JOIN datasets d ON d.id = e.dataset_id"
                + " WHERE e.processed_at IS NULL AND e.id > ? ORDER BY e.id LIMIT 1"
                + " FOR UPDATE OF e SKIP LOCKED")
        .param(after)
        .query(Event.class)
        .optional()
        .orElse(null);
  }

  private Map<Long, Long> users(String dataset) {
    return annotators.of(
        labelStudios
            .running(dataset)
            .orElseThrow(() -> new IllegalStateException("its Label Studio is stopped")));
  }

  private void failed(Event event, RuntimeException e) {
    var error = String.valueOf(e.getMessage());
    jdbc.sql("UPDATE webhook_events SET error = ? WHERE id = ?")
        .params(error.substring(0, Math.min(error.length(), 500)), event.id())
        .update();
    // Once per event: the sweep retries it every minute.
    if (event.error() == null) log.warn("Webhook event {}: failed, retrying", event.id(), e);
  }
}
