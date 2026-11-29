package io.github.tanhoangkhoanguyen.vidstream.dataset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

// Not rolled back: a refused creation must leave nothing behind. Cleaned up after each test.
@JdbcTest(properties = "vidstream.role=web")
@Import(PostgresTestConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DatasetCreationIT {

  static final DatasetSpec SPEC = new DatasetSpec("music-2026", "11", 12, 5, 30, 50);

  @Autowired JdbcClient jdbc;
  @Autowired PlatformTransactionManager txManager;
  final List<String> buckets = new ArrayList<>();
  final List<Object> events = new ArrayList<>();

  @BeforeEach
  void signIn() {
    jdbc.sql("INSERT INTO users (box_user_id, login) VALUES ('u1', 'a@usf.test')").update();
  }

  @AfterEach
  void cleanUp() {
    jdbc.sql("DELETE FROM dataset_members").update();
    jdbc.sql("DELETE FROM datasets").update();
    jdbc.sql("DELETE FROM users").update();
  }

  DatasetCreation creation(boolean canRead, Consumer<String> buckets) {
    return new DatasetCreation(
        jdbc, new TransactionTemplate(txManager), (token, folder) -> canRead, buckets, events::add);
  }

  DatasetCreation creation() {
    return creation(true, buckets::add);
  }

  List<String> rows() {
    return jdbc.sql(
            "SELECT d.name || ':' || d.box_folder_id || ':' || u.box_user_id FROM datasets d"
                + " LEFT JOIN dataset_members m ON m.dataset_id = d.id"
                + " LEFT JOIN users u ON u.id = m.user_id ORDER BY d.id")
        .query(String.class)
        .list();
  }

  @Test
  void aReaderOfTheFolderCreatesItWithItsBucketAndIsItsMember() {
    creation().create(SPEC, "u1", "token");

    assertThat(rows()).containsExactly("music-2026:11:u1");
    assertThat(buckets).containsExactly("clips-music-2026");
    assertThat(events).containsExactly(new DatasetCreated("music-2026"));
  }

  @Test
  void someoneWhoCannotReadTheFolderIsRefused() {
    assertThatThrownBy(() -> creation(false, buckets::add).create(SPEC, "u1", "token"))
        .isInstanceOf(DatasetRefusedException.class);

    assertThat(rows()).isEmpty();
    assertThat(buckets).isEmpty();
    assertThat(events).isEmpty();
  }

  @Test
  void aTakenNameOrFolderIsRefusedBeforeAnyBucket() {
    creation().create(SPEC, "u1", "token");
    buckets.clear();
    events.clear();

    var sameName = new DatasetSpec("music-2026", "12", 12, 5, 30, 50);
    var sameFolder = new DatasetSpec("other", "11", 12, 5, 30, 50);
    for (var spec : List.of(sameName, sameFolder)) {
      assertThatThrownBy(() -> creation().create(spec, "u1", "token"))
          .isInstanceOf(DatasetRefusedException.class)
          .hasMessageContaining("already");
    }

    assertThat(rows()).containsExactly("music-2026:11:u1");
    assertThat(buckets).isEmpty();
    assertThat(events).isEmpty();
  }

  @Test
  void noBucketNoDataset() {
    Consumer<String> failing =
        bucket -> {
          throw new IllegalStateException("store down");
        };

    assertThatThrownBy(() -> creation(true, failing).create(SPEC, "u1", "token"))
        .hasMessage("store down");

    assertThat(rows()).isEmpty();
  }
}
