package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static io.github.tanhoangkhoanguyen.vidstream.labelstudio.LabelStudioContainer.GATE_SECRET;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The patched image as VidStream uses it: sign-in by the gate (docs/spikes/label-studio/sso.md), as
 * the proxy calls it, and the server's calls.
 */
class LabelStudioSsoIT {

  static final LabelStudioContainer LS = new LabelStudioContainer();
  static final String WHOAMI = "/api/current-user/whoami";
  static final JsonMapper JSON = new JsonMapper();

  @BeforeAll
  static void start() {
    LS.start();
  }

  @AfterAll
  static void stop() {
    LS.stop();
  }

  /** Keeps Label Studio's session cookie, as a browser does. HTTP/1.1: uwsgi, no h2c upgrade. */
  final HttpClient browser =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .cookieHandler(new CookieManager())
          .build();

  HttpResponse<String> get(String path, String... headers) throws Exception {
    var request = HttpRequest.newBuilder(LS.url(path));
    if (headers.length > 0) request.headers(headers);
    return browser.send(request.build(), BodyHandlers.ofString());
  }

  JsonNode whoami(String user) throws Exception {
    var response = get(WHOAMI, "X-Vidstream-Gate", GATE_SECRET, "X-Vidstream-User", user);
    assertThat(response.statusCode()).isEqualTo(200);
    return JSON.readTree(response.body());
  }

  @Test
  void gatesMemberIsSignedInAsOneAccountWhateverTheCase() throws Exception {
    var first = whoami("Member.One@Example.edu");
    var again = whoami("member.one@example.edu");

    assertThat(first.get("email").asString()).isEqualTo("member.one@example.edu");
    assertThat(again.get("id")).isEqualTo(first.get("id"));
    assertThat(first.get("active_organization").isNull()).isFalse();
  }

  @Test
  void userWithoutTheGatesSecretIsIgnored() throws Exception {
    var admin = LabelStudioContainer.ADMIN;
    assertThat(get(WHOAMI, "X-Vidstream-User", admin).statusCode()).isEqualTo(401);
    assertThat(get(WHOAMI, "X-Vidstream-Gate", "wrong", "X-Vidstream-User", admin).statusCode())
        .isEqualTo(401);
  }

  /** uwsgi joins both names into one header: "member, other" (docs/spikes/k3s.md). */
  @Test
  void aUserSentWithUnderscoresIsRefused() throws Exception {
    var response =
        get(
            WHOAMI,
            "X-Vidstream-Gate",
            GATE_SECRET,
            "X-Vidstream-User",
            "member.three@example.edu",
            "X_Vidstream_User",
            "other@example.edu");

    assertThat(response.statusCode()).isEqualTo(401);
  }

  @Test
  void sessionCookieAloneIsUseless() throws Exception {
    whoami("member.two@example.edu");

    assertThat(get(WHOAMI).statusCode()).isEqualTo(401);
  }

  /** With the admin token; Label Studio validates the label config. */
  @Test
  void serverCreatesTheProjectWithTheAdminToken() throws Exception {
    var body =
        JSON.writeValueAsString(Map.of("title", "music-2026", "label_config", LabelConfig.INITIAL));
    var request =
        HttpRequest.newBuilder(LS.url("/api/projects"))
            .header("Authorization", "Token " + LabelStudioContainer.TOKEN)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();

    assertThat(browser.send(request, BodyHandlers.ofString()).statusCode()).isEqualTo(201);
  }
}
