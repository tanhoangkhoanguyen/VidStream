package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import org.testcontainers.containers.ContainerLaunchException;
import org.testcontainers.containers.GenericContainer;

/**
 * The patched image (Gradle's {@code labelStudioImage}) on SQLite, with a fixed admin token and
 * gate secret. Its start crashes at times (exit 139, docs/spikes/label-studio/sso.md): a dead start
 * is retried at once.
 */
final class LabelStudioContainer extends GenericContainer<LabelStudioContainer> {

  static final String ADMIN = "admin@vidstream.test";
  static final String TOKEN = "it-admin-token";
  static final String GATE_SECRET = "it-gate-secret";

  private static final Duration START = Duration.ofMinutes(3);

  LabelStudioContainer() {
    super("vidstream-label-studio:it");
    withCommand("label-studio-uwsgi");
    withEnv(
        Map.of(
            "LABEL_STUDIO_USERNAME",
            ADMIN,
            "LABEL_STUDIO_USER_TOKEN",
            TOKEN,
            "LABEL_STUDIO_ENABLE_LEGACY_API_TOKEN",
            "true",
            "LABEL_STUDIO_DISABLE_SIGNUP_WITHOUT_LINK",
            "true",
            "VIDSTREAM_GATE_SECRET",
            GATE_SECRET,
            "UWSGI_PROCESSES",
            "2"));
    withExposedPorts(8000);
    withStartupAttempts(5);
  }

  URI url(String path) {
    return URI.create("http://" + getHost() + ":" + getMappedPort(8000) + path);
  }

  /** Healthy, or a launch failure as soon as it exits: the next attempt starts at once. */
  @Override
  protected void waitUntilContainerStarted() {
    long deadline = System.nanoTime() + START.toNanos();
    try (var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
      var health = HttpRequest.newBuilder(url("/health")).timeout(Duration.ofSeconds(3)).build();
      while (System.nanoTime() < deadline) {
        if (!isRunning()) throw new ContainerLaunchException("Label Studio exited while starting");
        try {
          if (http.send(health, BodyHandlers.discarding()).statusCode() == 200) return;
        } catch (IOException e) {
          // Not listening yet.
        }
        Thread.sleep(1000);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    throw new ContainerLaunchException("Label Studio not healthy within " + START);
  }
}
