package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static com.github.tomakehurst.wiremock.client.WireMock.badRequest;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/** Against Label Studio 1.23.2's recorded responses. */
class LabelStudioClientTest {

  // No h2c: the JDK client's plain-HTTP upgrade breaks WireMock.
  @RegisterExtension
  static WireMockExtension ls =
      WireMockExtension.newInstance()
          .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
          .build();

  static final String SETTINGS = "{\"title\": \"music-2026\", \"maximum_annotations\": 1}";

  final LabelStudioClient client =
      new LabelStudioClient(RestClient.builder(), URI.create(ls.baseUrl()), "admin-token");

  @Test
  void findsTheProjectWithExactlyThatTitle() {
    ls.stubFor(
        get(urlPathEqualTo("/api/projects"))
            .withHeader("Authorization", equalTo("Token admin-token"))
            .withQueryParam("title", equalTo("music-2026"))
            .willReturn(okJson(Fixtures.read("label-studio/projects.json"))));
    ls.stubFor(
        get(urlPathEqualTo("/api/projects"))
            .withQueryParam("title", equalTo("music"))
            .willReturn(okJson(Fixtures.read("label-studio/projects.json"))));

    var project = client.project("music-2026").orElseThrow();

    assertThat(project.id()).isEqualTo(1);
    assertThat(project.labelConfig()).startsWith("<View>");
    assertThat(project.maximumAnnotations()).isEqualTo(1);
    assertThat(client.project("music")).isEmpty(); // Label Studio's filter matched part of it.
  }

  @Test
  void createsAProjectLabeledOncePerTask() {
    ls.stubFor(
        post("/api/projects")
            .withRequestBody(
                equalToJson(
                    "{\"title\": \"music-2026\", \"label_config\": \"<View/>\","
                        + " \"maximum_annotations\": 1}"))
            .willReturn(okJson(Fixtures.read("label-studio/project.json")).withStatus(201)));

    assertThat(client.createProject("music-2026", "<View/>").id()).isEqualTo(1);
  }

  /** Not the label config: annotators edit it. */
  @Test
  void updatesTheProject() {
    ls.stubFor(
        patch(urlPathEqualTo("/api/projects/1"))
            .withRequestBody(equalToJson(SETTINGS))
            .willReturn(okJson(Fixtures.read("label-studio/project.json"))));

    assertThat(client.updateProject(1, "music-2026").title()).isEqualTo("music-2026");
  }

  /** Label Studio's uwsgi reads a chunked body as empty. */
  @Test
  void bodiesHaveALength() {
    ls.stubFor(
        patch(urlPathEqualTo("/api/projects/1"))
            .willReturn(okJson(Fixtures.read("label-studio/project.json"))));

    client.updateProject(1, "music-2026");

    ls.verify(
        patchRequestedFor(urlPathEqualTo("/api/projects/1"))
            .withHeader("Content-Length", matching("[1-9][0-9]*"))
            .withoutHeader("Transfer-Encoding"));
  }

  @Test
  void rejectedConfigKeepsLabelStudiosReason() {
    ls.stubFor(
        post("/api/projects")
            .willReturn(
                badRequest()
                    .withHeader("Content-Type", "application/json")
                    .withBody(Fixtures.read("label-studio/error-400.json"))));

    assertThatThrownBy(() -> client.createProject("music-2026", "<View><Broken"))
        .isInstanceOf(HttpClientErrorException.BadRequest.class)
        .hasMessageContaining("Couldn't find end of Start Tag Broken");
  }
}
