package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@JdbcTest(properties = "vidstream.role=web")
@Import(PostgresTestConfig.class)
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

  List<String> stored() {
    return jdbc.sql(
            "SELECT name || ':' || coalesce(ls_project_id::text, '-') FROM datasets WHERE active"
                + " ORDER BY name")
        .query(String.class)
        .list();
  }

  LabelStudioSync sync(LabelStudioSync.Setup setup) {
    return new LabelStudioSync(jdbc, setup, Duration.ofMillis(1));
  }

  @Test
  void keepsTheProjectIdAndPassesItBack() {
    sync((dataset, stored) -> dataset.equals("a") ? 7 : 8).syncAll();
    assertThat(stored()).containsExactly("a:7", "b:8");

    // a's project was deleted in Label Studio and made again.
    var given = new ArrayList<String>();
    sync(
            (dataset, stored) -> {
              given.add(dataset + ":" + stored.getAsLong());
              return dataset.equals("a") ? 9 : stored.getAsLong();
            })
        .syncAll();

    assertThat(given).containsExactly("a:7", "b:8");
    assertThat(stored()).containsExactly("a:9", "b:8");
  }

  @Test
  void retriesOnlyTheFailedDatasetUntilItIsSetUp() {
    var calls = new ArrayList<String>();
    sync(
            (dataset, stored) -> {
              calls.add(dataset);
              if (calls.equals(List.of("a"))) throw new IllegalStateException("still starting");
              return dataset.equals("a") ? 7 : 8;
            })
        .syncAll();

    assertThat(calls).containsExactly("a", "b", "a");
    assertThat(stored()).containsExactly("a:7", "b:8");
  }
}
