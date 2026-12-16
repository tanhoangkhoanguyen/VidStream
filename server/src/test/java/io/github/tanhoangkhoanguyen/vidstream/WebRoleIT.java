package io.github.tanhoangkhoanguyen.vidstream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;

import io.github.tanhoangkhoanguyen.vidstream.auth.DatasetAuthorities;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetCreation;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetRefusedException;
import io.github.tanhoangkhoanguyen.vidstream.dataset.DatasetSpec;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.InstanceSecrets;
import io.github.tanhoangkhoanguyen.vidstream.labelstudio.Instances;
import io.github.tanhoangkhoanguyen.vidstream.review.LabelingProgress;
import io.github.tanhoangkhoanguyen.vidstream.review.LabelingProgress.Progress;
import io.github.tanhoangkhoanguyen.vidstream.review.Merges;
import io.github.tanhoangkhoanguyen.vidstream.storage.GarageAdmin;
import io.github.tanhoangkhoanguyen.vidstream.version.Versions;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {"vidstream.role=web", "management.server.port=0"})
@AutoConfigureMockMvc
@Import(PostgresTestConfig.class)
class WebRoleIT {

  @Autowired MockMvcTester mvc;
  @Autowired InstanceSecrets secrets;

  // Its Box and bucket calls are DatasetCreationIT's.
  @MockitoBean DatasetCreation creation;
  // No Garage here: GarageAdminIT sets one up.
  @MockitoBean GarageAdmin garage;
  // No cluster here: OperatorIT applies Datasets on k3s.
  @MockitoBean Instances instances;
  // Their checks: MergesIT.
  @MockitoBean Merges merges;
  // Its counts: LabelingProgressIT.
  @MockitoBean LabelingProgress progress;
  // Their data: VersionsIT.
  @MockitoBean Versions versions;

  @BeforeEach
  void setUp() {
    given(progress.of(any())).willReturn(new Progress(4, 1));
  }

  @LocalServerPort int port;

  @LocalManagementPort int managementPort;

  RestTestClient client(int port) {
    return RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
  }

  @Test
  void managementExposesOnlyHealthInfoPrometheus() {
    var management = client(managementPort);
    management
        .get()
        .uri("/actuator/health")
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody()
        .jsonPath("$.status")
        .isEqualTo("UP");
    management.get().uri("/actuator/info").exchange().expectStatus().isOk();
    management.get().uri("/actuator/prometheus").exchange().expectStatus().isOk();
    // Not exposed: falls through to sign-in.
    management
        .get()
        .uri("/actuator/env")
        .exchange()
        .expectStatus()
        .value(status -> assertThat(status).isNotEqualTo(200));
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/actuator/health"})
  void anonymousIsSentToBoxSignIn(String path) {
    client(port)
        .get()
        .uri(path)
        .exchange()
        .expectStatus()
        .isFound()
        .expectHeader()
        .location("http://localhost:" + port + "/oauth2/authorization/box");
  }

  @Test
  void signInRedirectsToBoxConsent() {
    client(port)
        .get()
        .uri("/oauth2/authorization/box")
        .exchange()
        .expectStatus()
        .isFound()
        .expectHeader()
        .value(
            "Location",
            location ->
                assertThat(location)
                    .startsWith("https://account.box.com/api/oauth2/authorize?")
                    .contains("client_id=test-client", "state=")
                    .contains("redirect_uri=http://localhost:" + port + "/login/oauth2/code/box"))
        .expectHeader()
        .value(
            "Set-Cookie",
            cookie ->
                assertThat(cookie)
                    .startsWith("vs_session=")
                    .contains(
                        "Max-Age=28800",
                        "Domain=vidstream.test",
                        "Secure",
                        "HttpOnly",
                        "SameSite=Lax"));
  }

  @Test
  void logoutNeedsCsrf() {
    assertThat(mvc.post().uri("/logout").with(oauth2Login())).hasStatus(HttpStatus.FORBIDDEN);
  }

  MockMvcTester.MockMvcRequestBuilder gate(String host) {
    return mvc.get().uri("https://" + host + "/internal/gate");
  }

  final RequestPostProcessor member =
      oauth2Login()
          .attributes(a -> a.put("login", "member@example.edu"))
          .authorities(DatasetAuthorities.of("a"));

  @Test
  void gateLetsMembersIntoTheirDatasetsOnly() {
    given(instances.ready("a")).willReturn(true);
    assertThat(gate("a.vidstream.test").with(member))
        .hasStatus(HttpStatus.OK)
        .hasHeader("X-Vidstream-User", "member@example.edu")
        .hasHeader("X-Vidstream-Gate", secrets.gateSecret("a"));
    assertThat(gate("A.Vidstream.Test").with(member)).hasStatus(HttpStatus.OK);
    assertThat(gate("b.vidstream.test").with(member)).hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(gate("a.other.test").with(member)).hasStatus(HttpStatus.UNAUTHORIZED);
    assertThat(gate("vidstream.test").with(member)).hasStatus(HttpStatus.UNAUTHORIZED);
    // No login: no one for Label Studio to sign in.
    assertThat(gate("a.vidstream.test").with(oauth2Login().authorities(DatasetAuthorities.of("a"))))
        .hasStatus(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void gateStartsAStoppedInstanceAndAsksForARefresh() {
    assertThat(gate("a.vidstream.test").with(member))
        .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
        .hasHeader("Retry-After", "120")
        .doesNotContainHeader("X-Vidstream-Gate")
        .bodyText()
        .contains("Refresh this page");
    then(instances).should().markUsed("a");
  }

  @Test
  void pagesShowOnlyMemberDatasets() {
    var member = oauth2Login().authorities(DatasetAuthorities.of("a"));
    assertThat(mvc.get().uri("/").with(member))
        .hasStatusOk()
        .bodyText()
        .contains("href=\"/datasets/a\"", "name=\"_csrf\"")
        .doesNotContain("/datasets/b");
    assertThat(mvc.get().uri("/datasets/a").with(member))
        .hasStatusOk()
        .bodyText()
        .contains(
            "href=\"https://a.vidstream.test/\"",
            "action=\"/datasets/a/scan\"",
            "No videos yet",
            "25% labeled (1 of 4 clips)",
            "<progress value=\"1\" max=\"4\">",
            "action=\"/datasets/a/merges\"")
        // No failed videos: nothing to retry.
        .doesNotContain("retry-failed");
    assertThat(mvc.get().uri("/datasets/b").with(member)).hasStatus(HttpStatus.NOT_FOUND);
  }

  @Test
  void membersStartScansWithCsrf() {
    var member = oauth2Login().authorities(DatasetAuthorities.of("a"));
    assertThat(mvc.post().uri("/datasets/a/scan").with(member).with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/datasets/a");
    assertThat(mvc.post().uri("/datasets/b/scan").with(member).with(csrf()))
        .hasStatus(HttpStatus.NOT_FOUND);
    assertThat(mvc.post().uri("/datasets/a/scan").with(member)).hasStatus(HttpStatus.FORBIDDEN);
  }

  /** What a retry resets: FailedVideosIT. */
  @Test
  void membersRetryFailedVideosWithCsrf() {
    var member = oauth2Login().authorities(DatasetAuthorities.of("a"));
    assertThat(mvc.post().uri("/datasets/a/retry-failed").with(member).with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .hasRedirectedUrl("/datasets/a")
        .flash()
        .containsEntry("notice", "Failed videos retried: 0.");
    assertThat(mvc.post().uri("/datasets/b/retry-failed").with(member).with(csrf()))
        .hasStatus(HttpStatus.NOT_FOUND);
    assertThat(mvc.post().uri("/datasets/a/retry-failed").with(member))
        .hasStatus(HttpStatus.FORBIDDEN);
  }

  MockMvcTester.MockMvcRequestBuilder merge(String dataset, String tasks) {
    return mvc.post()
        .uri("/datasets/" + dataset + "/merges")
        .param("tasks", tasks)
        .param("kind", "CLASS")
        .with(oauth2Login().authorities(DatasetAuthorities.of("a")))
        .with(csrf());
  }

  @Test
  void membersMergeByTaskIdsAndSeeWhyOneIsRefused() {
    assertThat(merge("a", "#12, 15\n40"))
        .hasRedirectedUrl("/datasets/a")
        .flash()
        .containsEntry("notice", "Merged.");
    then(merges).should().create("a", Merges.Kind.CLASS, List.of(12L, 15L, 40L), "user");

    assertThat(merge("a", "12, x")).flash().containsEntry("notice", "Not a task ID: x.");
    willThrow(new IllegalArgumentException("Not labeled yet: 4."))
        .given(merges)
        .create(any(), any(), any(), any());
    assertThat(merge("a", "1, 4")).flash().containsEntry("notice", "Not labeled yet: 4.");
    assertThat(merge("b", "1, 2")).hasStatus(HttpStatus.NOT_FOUND);
  }

  @Test
  void membersSeeAndDeleteMerges() {
    var member = oauth2Login().authorities(DatasetAuthorities.of("a"));
    given(merges.list("a"))
        .willReturn(
            List.of(
                new Merges.Merge(
                    7,
                    Merges.Kind.CLASS,
                    List.of(1L, 2L),
                    "a@b.edu",
                    OffsetDateTime.parse("2026-12-05T10:00Z"))));
    assertThat(mvc.get().uri("/datasets/a").with(member))
        .bodyText()
        .contains("1, 2", "2026-12-05 10:00", "action=\"/datasets/a/merges/7/delete\"");

    given(merges.delete("a", 7)).willReturn(true);
    assertThat(
            mvc.post()
                .uri("/datasets/a/merges/7/delete")
                .with(oauth2Login().authorities(DatasetAuthorities.of("a")))
                .with(csrf()))
        .hasRedirectedUrl("/datasets/a")
        .flash()
        .containsEntry("notice", "Merge deleted.");
  }

  @Test
  void membersMakeAndSeeVersions() {
    given(versions.list("a"))
        .willReturn(
            List.of(
                new Versions.Version(
                    3, 12, "ab".repeat(32), "a@b.edu", OffsetDateTime.parse("2026-12-06T10:00Z"))));
    assertThat(
            mvc.get()
                .uri("/datasets/a")
                .with(oauth2Login().authorities(DatasetAuthorities.of("a"))))
        .bodyText()
        .contains(
            "action=\"/datasets/a/versions\"",
            "ab".repeat(32),
            "2026-12-06 10:00",
            "href=\"/datasets/a/versions/3/data.jsonl\"",
            "href=\"/datasets/a/versions/3/manifest.json\"");

    given(versions.create("a", "user")).willReturn(3);
    assertThat(
            mvc.post()
                .uri("/datasets/a/versions")
                .with(oauth2Login().authorities(DatasetAuthorities.of("a")))
                .with(csrf()))
        .hasRedirectedUrl("/datasets/a")
        .flash()
        .containsEntry("notice", "Version 3 made.");
  }

  @Test
  void membersDownloadAVersionGunzippedOthersGet404() throws Exception {
    var gzipped = new ByteArrayOutputStream();
    try (var out = new GZIPOutputStream(gzipped)) {
      out.write("{\"ranges\":[]}\n".getBytes());
    }
    given(versions.data("a", 1))
        .willReturn(Optional.of(new Versions.Data(14, gzipped.toByteArray())));
    given(versions.manifest("a", 1)).willReturn(Optional.of("{\"version\": 1}"));
    var member = oauth2Login().authorities(DatasetAuthorities.of("a"));

    assertThat(mvc.get().uri("/datasets/a/versions/1/data.jsonl").with(member))
        .hasStatusOk()
        .hasHeader("Content-Length", "14")
        .hasHeader("Content-Disposition", "attachment; filename=\"a-v1.jsonl\"")
        .hasBodyTextEqualTo("{\"ranges\":[]}\n");
    assertThat(mvc.get().uri("/datasets/a/versions/1/manifest.json").with(member))
        .hasStatusOk()
        .hasBodyTextEqualTo("{\"version\": 1}");
    assertThat(mvc.get().uri("/datasets/a/versions/2/data.jsonl").with(member))
        .hasStatus(HttpStatus.NOT_FOUND);
    assertThat(mvc.get().uri("/datasets/b/versions/1/data.jsonl").with(member))
        .hasStatus(HttpStatus.NOT_FOUND);
  }

  @Test
  void homeExplainsNoDatasets() {
    assertThat(mvc.get().uri("/").with(oauth2Login()))
        .hasStatusOk()
        .bodyText()
        .contains("No datasets yet", "action=\"/datasets\"");
  }

  MockMvcTester.MockMvcRequestBuilder create(String name, String boxFolderId) {
    return mvc.post()
        .uri("/datasets")
        .param("name", name)
        .param("boxFolderId", boxFolderId)
        .with(oauth2Login())
        .with(csrf());
  }

  @Test
  void aCreatorEntersTheirNewDatasetWithoutSigningInAgain() {
    var created = create(" new-set ", "42").exchange();
    assertThat(created).hasStatus(HttpStatus.FOUND).hasRedirectedUrl("/datasets/new-set");
    // oauth2Login()'s defaults: the user and access token.
    then(creation)
        .should()
        .create(DatasetSpec.withDefaults("new-set", "42"), "user", "access-token");

    var session = (MockHttpSession) created.getMvcResult().getRequest().getSession(false);
    assertThat(mvc.get().uri("/datasets/new-set").session(session)).hasStatusOk();
  }

  @Test
  void aRefusedDatasetGoesBackHomeWithTheReason() {
    assertThat(create("Bad Name", "42"))
        .hasRedirectedUrl("/")
        .flash()
        .hasEntrySatisfying("notice", n -> assertThat((String) n).contains("DNS label"));
    then(creation).shouldHaveNoInteractions();

    willThrow(DatasetRefusedException.class).given(creation).create(any(), any(), any());
    assertThat(create("taken", "42")).hasRedirectedUrl("/").flash().containsKey("notice");
  }

  @Test
  void creatingNeedsCsrf() {
    assertThat(
            mvc.post()
                .uri("/datasets")
                .param("name", "new-set")
                .param("boxFolderId", "42")
                .with(oauth2Login()))
        .hasStatus(HttpStatus.FORBIDDEN);
    then(creation).shouldHaveNoInteractions();
  }

  @Test
  void gateRejectsNoSession() {
    assertThat(gate("a.vidstream.test")).hasStatus(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void logoutClearsSessionCookie() {
    assertThat(mvc.post().uri("/logout").with(oauth2Login()).with(csrf()))
        .hasStatus(HttpStatus.FOUND)
        .cookies()
        .hasMaxAge("vs_session", Duration.ZERO);
  }
}
