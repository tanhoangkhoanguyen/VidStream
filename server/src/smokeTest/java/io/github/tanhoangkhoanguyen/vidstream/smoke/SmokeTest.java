package io.github.tanhoangkhoanguyen.vidstream.smoke;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole flow on the cluster from {@code deploy/overlays/k3d/up.sh smoke}, as a member's
 * browser: sign in with Box (fake), create a dataset and scan it; its video is probed, chunked and
 * imported, and its clips are tasks in its Label Studio, through the gate.
 */
class SmokeTest {

  static final String WEB = "https://vidstream.localhost";
  // Box's one video (deploy/overlays/smoke): 40 s in 12 s clips, the last 4 s merged into the 3rd.
  static final int CLIPS = 3;

  final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
  // Redirects not followed: they are what is checked.
  final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();
  final JsonMapper json = new JsonMapper();

  @Test
  void aVideoInBoxBecomesClipsToLabel() throws Exception {
    signIn();
    // A Box folder is one dataset's: new ones each run, which the fake Box all has.
    var folder = Long.toString(Instant.now().getEpochSecond());
    var dataset = "smoke-" + folder;
    var csrf = csrf();
    assertRedirect(
        post("/datasets", Map.of("name", dataset, "boxFolderId", folder, "_csrf", csrf)),
        "/datasets/" + dataset);
    assertRedirect(
        post("/datasets/" + dataset + "/scan", Map.of("_csrf", csrf)), "/datasets/" + dataset);

    // Its Label Studio starts first (a few minutes), then the clips are imported.
    var labelStudio = "https://" + dataset + ".vidstream.localhost";
    var project =
        await()
            .atMost(Duration.ofMinutes(10))
            .pollInterval(Duration.ofSeconds(10))
            .ignoreExceptions()
            .until(
                () -> read(get(labelStudio + "/api/projects")).at("/results/0"),
                p -> p.path("task_number").asInt(0) == CLIPS);

    var tasks = read(get(labelStudio + "/api/tasks?project=" + project.path("id").asInt()));
    var video = URI.create(labelStudio + "/").resolve(tasks.at("/tasks/0/data/video").asString());
    // As the player: Label Studio resolves it to a signed link to the clip in the bucket.
    var clip =
        HttpClient.newBuilder()
            .cookieHandler(cookies)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
            .send(HttpRequest.newBuilder(video).build(), HttpResponse.BodyHandlers.ofByteArray());
    assertThat(clip.statusCode()).isEqualTo(200);
    // An MP4 starts with its ftyp box.
    assertThat(new String(Arrays.copyOfRange(clip.body(), 4, 8), UTF_8)).isEqualTo("ftyp");
  }

  /** Box's consent is skipped: its callback gets the state back, as from Box. */
  void signIn() throws Exception {
    var consent =
        get(WEB + "/oauth2/authorization/box").headers().firstValue("Location").orElseThrow();
    var state = Pattern.compile("[?&]state=([^&]+)").matcher(consent);
    assertThat(state.find()).as("state in %s", consent).isTrue();
    assertRedirect(get(WEB + "/login/oauth2/code/box?code=smoke&state=" + state.group(1)), "/");
  }

  String csrf() throws Exception {
    var form = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(get(WEB + "/").body());
    assertThat(form.find()).as("a CSRF token on the home page").isTrue();
    return form.group(1);
  }

  HttpResponse<String> get(String url) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString());
  }

  HttpResponse<String> post(String path, Map<String, String> form) throws Exception {
    var body =
        form.entrySet().stream()
            .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), UTF_8))
            .collect(Collectors.joining("&"));
    return http.send(
        HttpRequest.newBuilder(URI.create(WEB + path))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }

  JsonNode read(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.uri().toString()).isEqualTo(200);
    return json.readTree(response.body());
  }

  static void assertRedirect(HttpResponse<String> response, String path) {
    assertThat(response.statusCode()).as(response.uri().toString()).isEqualTo(302);
    assertThat(response.headers().firstValue("Location"))
        .hasValueSatisfying(l -> assertThat(l).endsWith(path));
  }
}
