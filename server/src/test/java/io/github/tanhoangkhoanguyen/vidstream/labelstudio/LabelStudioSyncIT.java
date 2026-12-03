package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetCreated;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// The sync thread reads on its own connection: rows are committed, so each test cleans up.
@JdbcTest(properties = "vidstream.role=web")
@Import(PostgresTestConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class LabelStudioSyncIT {

  @Autowired JdbcClient jdbc;

  @BeforeEach
  void setUp() {
    jdbc.sql(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds,"
                + " fps, chunk_clips, active) VALUES ('a', '1', 12, 5, 30, 50, true),"
                + " ('b', '2', 12, 5, 30, 50, true), ('old', '3', 12, 5, 30, 50, false)")
        .update();
  }

  @AfterEach
  void cleanUp() {
    jdbc.sql("DELETE FROM datasets WHERE name IN ('a', 'b', 'c', 'old')").update();
  }

  List<String> stored() {
    return jdbc.sql(
            "SELECT name || ':' || coalesce(ls_project_id::text, '-') FROM datasets WHERE active"
                + " ORDER BY name")
        .query(String.class)
        .list();
  }

  LabelStudioSync sync(LabelStudioSync.Setup setup) {
    return new LabelStudioSync(jdbc, setup, Duration.ofMillis(50));
  }

  @Test
  void keepsTheProjectIdAndPassesItBack() {
    assertThat(sync((dataset, stored) -> dataset.equals("a") ? 7 : 8).sync(List.of("a", "b")))
        .isEmpty();
    assertThat(stored()).containsExactly("a:7", "b:8");

    // a's project was deleted in Label Studio and made again.
    var given = new ArrayList<String>();
    sync(
            (dataset, stored) -> {
              given.add(dataset + ":" + stored.getAsLong());
              return dataset.equals("a") ? 9 : stored.getAsLong();
            })
        .sync(List.of("a", "b"));

    assertThat(given).containsExactly("a:7", "b:8");
    assertThat(stored()).containsExactly("a:9", "b:8");
  }

  @Test
  void setsUpActiveDatasetsAtStartRetriesFailuresAndACreatedOneAtOnce() throws Exception {
    var calls = new LinkedBlockingQueue<String>();
    var attempts = new AtomicInteger();
    var sync =
        sync((dataset, stored) -> {
          calls.add(dataset);
          if (attempts.incrementAndGet() == 1) throw new IllegalStateException("starting");
          return switch (dataset) {
            case "a" -> 7;
            case "b" -> 8;
            default -> 9;
          };
        });
    var thread = Thread.ofVirtual().start(sync::run);
    try {
      assertThat(List.of(calls.poll(5, SECONDS), calls.poll(5, SECONDS)))
          .as("active at start")
          .containsExactly("a", "b");
      assertThat(calls.poll(5, SECONDS)).as("retried").isEqualTo("a");
      assertThat(calls.poll(300, MILLISECONDS)).as("idle").isNull();

      jdbc.sql(
              "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds,"
                  + " fps, chunk_clips) VALUES ('c', '4', 12, 5, 30, 50)")
          .update();
      sync.onCreated(new DatasetCreated("c"));
      assertThat(calls.poll(5, SECONDS)).as("created").isEqualTo("c");
      await().atMost(Duration.ofSeconds(5)).until(() -> stored().contains("c:9"));
    } finally {
      thread.interrupt();
      thread.join(5000);
    }
    assertThat(thread.isAlive()).isFalse();
    assertThat(stored()).containsExactly("a:7", "b:8", "c:9");
  }
}
