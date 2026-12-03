package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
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

// The import thread reads on its own connection: rows are committed, so each test cleans up.
@JdbcTest(properties = "vidstream.role=web")
@Import(PostgresTestConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TaskImportsIT {

  @Autowired JdbcClient jdbc;
  long dataset;

  @BeforeEach
  void setUp() {
    dataset =
        jdbc.sql(
                "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds,"
                    + " fps, chunk_clips) VALUES ('imports', '1', 10, 5, 30, 50) RETURNING id")
            .query(Long.class)
            .single();
  }

  @AfterEach
  void cleanUp() {
    jdbc.sql("DELETE FROM videos WHERE dataset_id = ?").param(dataset).update();
    jdbc.sql("DELETE FROM datasets WHERE id = ?").param(dataset).update();
  }

  long video(String status) {
    return jdbc.sql(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
                + " VALUES (?, gen_random_uuid(), gen_random_uuid(), 1, ?) RETURNING id")
        .params(dataset, status)
        .query(Long.class)
        .single();
  }

  @Test
  void triesEveryClippedVideoAndReportsFailures() {
    long a = video("CLIPPED");
    long b = video("CLIPPED");
    video("IMPORTED");
    var calls = new ArrayList<Long>();
    var imports =
        new TaskImports(
            jdbc,
            id -> {
              calls.add(id);
              if (id == a) throw new IllegalStateException("instance down");
              return true;
            },
            TaskImports.RETRY);

    assertThat(imports.importAll()).isTrue();
    assertThat(calls).isEqualTo(List.of(a, b));
  }

  @Test
  void importsAtStartWhenWokenAndUntilAFailureClears() throws Exception {
    long a = video("CLIPPED");
    var calls = new LinkedBlockingQueue<Long>();
    var attempts = new AtomicInteger();
    var imports =
        new TaskImports(
            jdbc,
            id -> {
              calls.add(id);
              if (attempts.incrementAndGet() == 1) throw new IllegalStateException("instance down");
              return true;
            },
            Duration.ofMillis(50));
    var thread = Thread.ofVirtual().start(imports::run);
    try {
      assertThat(calls.poll(5, SECONDS)).as("at start").isEqualTo(a);
      assertThat(calls.poll(5, SECONDS)).as("retried").isEqualTo(a);
      assertThat(calls.poll(300, MILLISECONDS)).as("idle").isNull();

      imports.wake();
      assertThat(calls.poll(5, SECONDS)).as("woken").isEqualTo(a);
    } finally {
      thread.interrupt();
      thread.join(5000);
    }
    assertThat(thread.isAlive()).isFalse();
  }
}
