package io.github.tanhoangkhoanguyen.vidstream.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioClient.User;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudios;
import java.util.List;
import java.util.Optional;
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

// Each event commits on its own: no test transaction around them.
@JdbcTest(properties = "vidstream.role=web")
@Import({PostgresTestConfig.class, AnnotationEvents.class, Annotators.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class WebhookInboxIT {

  @Autowired JdbcClient jdbc;
  @Autowired PlatformTransactionManager txManager;
  @Autowired AnnotationEvents events;
  @Autowired Annotators annotators;
  final LabelStudios labelStudios = mock(LabelStudios.class);
  final LabelStudioClient ls = mock(LabelStudioClient.class);
  WebhookInbox inbox;
  long dataset;
  long unit;
  long user;

  long insert(String sql, Object... params) {
    return jdbc.sql(sql + " RETURNING id").params(params).query(Long.class).single();
  }

  @BeforeEach
  void setUp() {
    // Not a bean: no background pass to race with.
    inbox = new WebhookInbox(jdbc, txManager, events, labelStudios, annotators);
    given(ls.users())
        .willReturn(List.of(new User(1, "admin@vidstream.internal"), new User(2, "A@b.edu")));
    dataset =
        insert(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds, fps,"
                + " chunk_clips) VALUES ('a', '1', 12, 5, 30, 50)");
    var video =
        insert(
            "INSERT INTO videos (dataset_id, box_file_id, sha1, size_bytes, status)"
                + " VALUES (?, '1', 'aa', 1, 'IMPORTED')",
            dataset);
    unit =
        insert(
            "INSERT INTO units (video_id, first_clip_index, last_clip_index, start_ms, end_ms,"
                + " object_key) VALUES (?, 0, 0, 0, 12000, 'k')",
            video);
    user = insert("INSERT INTO users (box_user_id, login) VALUES ('42', 'a@b.edu')");
  }

  @AfterEach
  void cleanUp() {
    for (var table : List.of("webhook_events", "annotations", "units", "videos", "users")) {
      jdbc.sql("DELETE FROM " + table).update();
    }
    jdbc.sql("DELETE FROM datasets").update();
  }

  /** The created fixture, by Label Studio user 2, on a unit: our own, or not. */
  void received(long unitId) {
    var payload =
        Fixtures.read("label-studio/webhook-created.json")
            .replace("\"completed_by\": 1", "\"completed_by\": 2")
            .replace("\"fps\": 30,", "\"fps\": 30, \"unit_id\": " + unitId + ",");
    jdbc.sql("INSERT INTO webhook_events (dataset_id, action, payload) VALUES (?, 'x', ?::jsonb)")
        .params(dataset, payload)
        .update();
  }

  List<String> inbox() {
    return jdbc.sql(
            "SELECT concat_ws(' ', processed_at IS NOT NULL, error) FROM webhook_events"
                + " ORDER BY id")
        .query(String.class)
        .list();
  }

  @Test
  void eventsAreProcessedWithTheirAnnotatorFoundByLogin() {
    given(labelStudios.running("a")).willReturn(Optional.of(ls));
    received(unit);

    inbox.drain();

    assertThat(inbox()).containsExactly("t");
    assertThat(jdbc.sql("SELECT user_id FROM annotations").query(Long.class).single())
        .isEqualTo(user);
  }

  @Test
  void aFailedEventStaysWithItsErrorAndTheNextIsProcessed() {
    given(labelStudios.running("a")).willReturn(Optional.of(ls));
    received(unit + 1);
    received(unit);

    inbox.drain();

    assertThat(inbox()).containsExactly("f not a unit of the dataset: " + (unit + 1), "t");
  }

  @Test
  void aStoppedLabelStudioIsNotStarted() {
    given(labelStudios.running("a")).willReturn(Optional.empty());
    received(unit);

    inbox.drain();

    assertThat(inbox()).containsExactly("f its Label Studio is stopped");
  }
}
