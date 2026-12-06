package io.github.tanhoangkhoanguyen.vidstream.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import io.github.tanhoangkhoanguyen.vidstream.PostgresTestConfig;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.InstanceSecrets;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.Instances;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioSetup;
import io.github.tanhoangkhoanguyen.vidstream.storage.GarageAdmin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Label Studio's webhooks are stored as they come, from the instance whose secret they carry. */
@SpringBootTest(properties = "vidstream.role=web")
@AutoConfigureMockMvc
@Import(PostgresTestConfig.class)
class WebhookIT {

  @Autowired MockMvcTester mvc;
  @Autowired JdbcClient jdbc;
  @Autowired InstanceSecrets secrets;
  @MockitoBean GarageAdmin garage;
  @MockitoBean Instances instances;
  // Its processing: WebhookInboxIT.
  @MockitoBean WebhookInbox inbox;

  @BeforeEach
  void setUp() {
    jdbc.sql(
            "INSERT INTO datasets (name, box_folder_id, clip_seconds, min_last_clip_seconds, fps,"
                + " chunk_clips) VALUES ('a', '1', 12, 5, 30, 50)")
        .update();
  }

  @AfterEach
  void cleanUp() {
    jdbc.sql("DELETE FROM webhook_events").update();
    jdbc.sql("DELETE FROM datasets").update();
  }

  MockMvcTester.MockMvcRequestBuilder deliver(String dataset, String secret) {
    // No session and no CSRF token: as Label Studio sends it.
    return mvc.post()
        .uri("/internal/webhooks/label-studio/" + dataset)
        .header(LabelStudioSetup.SECRET_HEADER, secret)
        .contentType(MediaType.APPLICATION_JSON)
        .content(Fixtures.read("label-studio/webhook-created.json"));
  }

  long stored() {
    return jdbc.sql("SELECT count(*) FROM webhook_events").query(Long.class).single();
  }

  @Test
  void storesWhatItsInstanceSends() {
    assertThat(deliver("a", secrets.webhookSecret("a"))).hasStatus(HttpStatus.NO_CONTENT);

    assertThat(
            jdbc.sql(
                    "SELECT action, payload -> 'annotation' ->> 'id', processed_at IS NULL"
                        + " FROM webhook_events")
                .query((rs, n) -> rs.getString(1) + " " + rs.getString(2) + " " + rs.getBoolean(3))
                .single())
        .isEqualTo("ANNOTATION_CREATED 1 true");
    verify(inbox).wake();
  }

  @Test
  void refusesAnotherInstancesSecretOrNone() {
    assertThat(deliver("a", secrets.webhookSecret("b"))).hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(
            mvc.post()
                .uri("/internal/webhooks/label-studio/a")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(stored()).isZero();
    verifyNoInteractions(inbox);
  }

  @Test
  void anUnknownDatasetIsNotFound() {
    assertThat(deliver("b", secrets.webhookSecret("b"))).hasStatus(HttpStatus.NOT_FOUND);
    assertThat(stored()).isZero();
  }
}
