package io.github.tanhoangkhoanguyen.vidstream.review;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.github.tanhoangkhoanguyen.vidstream.labelstudio.InstanceSecrets;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioSetup;
import java.security.MessageDigest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Label Studio's webhooks (#122). They run inside an annotator's Submit, so this only stores them:
 * processing comes after the 204. Reached from inside the cluster only: Traefik routes no {@code
 * /internal/}.
 */
@RestController
@Profile("web")
class WebhookController {

  static final String PATH = "/internal/webhooks/label-studio/{dataset}";

  private final InstanceSecrets secrets;
  private final JdbcClient jdbc;
  private final WebhookInbox inbox;

  WebhookController(InstanceSecrets secrets, JdbcClient jdbc, WebhookInbox inbox) {
    this.secrets = secrets;
    this.jdbc = jdbc;
    this.inbox = inbox;
  }

  @PostMapping(PATH)
  ResponseEntity<Void> receive(
      @PathVariable String dataset,
      @RequestHeader(name = LabelStudioSetup.SECRET_HEADER, required = false) String secret,
      @RequestBody JsonNode payload) {
    if (secret == null
        || !MessageDigest.isEqual(
            secret.getBytes(UTF_8), secrets.webhookSecret(dataset).getBytes(UTF_8))) {
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }
    var stored =
        jdbc.sql(
                "INSERT INTO webhook_events (dataset_id, action, payload)"
                    + " SELECT id, ?, ?::jsonb FROM datasets WHERE name = ?")
            .params(payload.path("action").asString(), payload.toString(), dataset)
            .update();
    if (stored == 0) return ResponseEntity.notFound().build();
    inbox.wake();
    return ResponseEntity.noContent().build();
  }
}
