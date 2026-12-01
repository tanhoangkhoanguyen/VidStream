package io.github.tanhoangkhoanguyen.vidstream.labelstudio;

import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.notFound;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.patch;
import static com.github.tomakehurst.wiremock.client.WireMock.patchRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.github.tanhoangkhoanguyen.vidstream.Fixtures;
import io.github.tanhoangkhoanguyen.vidstream.storage.S3Properties;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.web.client.RestClient;

/** Against Label Studio 1.23.2's recorded responses: a first run, reruns. */
class LabelStudioSetupTest {

  @RegisterExtension
  static WireMockExtension ls =
      WireMockExtension.newInstance()
          .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
          .build();

  static final String DATASET = "music-2026";

  final InstanceSecrets secrets = new InstanceSecrets("test-master-key-0123456789abcdef");
  final List<String> readKeys = new ArrayList<>();
  final LabelStudioProperties props =
      new LabelStudioProperties(
          null,
          ls.baseUrl(),
          URI.create("http://s3.internal:3900"),
          URI.create("http://hooks.internal:8080"),
          null);
  final LabelStudioSetup setup =
      new LabelStudioSetup(
          new LabelStudios(RestClient.builder(), props, secrets, mock(Instances.class)),
          props,
          secrets,
          new S3Properties(null, null, "garage", null, null, null, null, null),
          (bucket, keyId, secret) -> readKeys.add(bucket + ":" + keyId + ":" + secret));

  void stubLists(String projects, String storages, String webhooks) {
    ls.stubFor(
        get(urlPathEqualTo("/api/projects"))
            .withHeader("Authorization", equalTo("Token " + secrets.apiToken("music-2026")))
            .willReturn(okJson(Fixtures.read("label-studio/" + projects))));
    ls.stubFor(
        get(urlPathEqualTo("/api/storages/s3"))
            .willReturn(okJson(Fixtures.read("label-studio/" + storages))));
    ls.stubFor(
        get(urlPathEqualTo("/api/webhooks"))
            .willReturn(okJson(Fixtures.read("label-studio/" + webhooks))));
  }

  @Test
  void firstRunMakesTheProjectItsStorageAndWebhook() {
    stubLists("projects-none.json", "s3-storages-none.json", "webhooks-none.json");
    ls.stubFor(
        post("/api/projects").willReturn(okJson(Fixtures.read("label-studio/project.json"))));
    ls.stubFor(
        post("/api/storages/s3").willReturn(okJson(Fixtures.read("label-studio/s3-storage.json"))));
    ls.stubFor(
        post("/api/webhooks").willReturn(okJson(Fixtures.read("label-studio/webhook.json"))));

    assertThat(setup.ensure(DATASET, OptionalLong.empty())).isEqualTo(1);

    assertThat(readKeys)
        .containsExactly(
            "clips-music-2026:" + secrets.s3KeyId(DATASET) + ":" + secrets.s3Secret(DATASET));

    ls.verify(
        postRequestedFor(urlPathEqualTo("/api/projects"))
            .withRequestBody(matchingJsonPath("$.label_config", equalTo(LabelConfig.INITIAL)))
            .withRequestBody(matchingJsonPath("$.title", equalTo("music-2026"))));
    ls.verify(
        postRequestedFor(urlPathEqualTo("/api/storages/s3"))
            .withRequestBody(
                equalToJson(
                    """
                    {"project": 1, "title": "clips", "bucket": "clips-music-2026",
                     "s3_endpoint": "http://s3.internal:3900", "region_name": "garage",
                     "aws_access_key_id": "%s", "aws_secret_access_key": "%s"}
                    """
                        .formatted(secrets.s3KeyId("music-2026"), secrets.s3Secret("music-2026")),
                    false,
                    true)));
    ls.verify(
        postRequestedFor(urlPathEqualTo("/api/webhooks"))
            .withRequestBody(
                matchingJsonPath(
                    "$.url",
                    equalTo(
                        "http://hooks.internal:8080/internal/webhooks/label-studio/music-2026")))
            .withRequestBody(
                matchingJsonPath(
                    "$.headers.X-Vidstream-Secret", equalTo(secrets.webhookSecret("music-2026")))));
  }

  void stubUpdates() {
    stubLists("projects.json", "s3-storages.json", "webhooks.json");
    ls.stubFor(
        patch(urlPathEqualTo("/api/projects/1"))
            .willReturn(okJson(Fixtures.read("label-studio/project.json"))));
    ls.stubFor(
        patch(urlPathEqualTo("/api/storages/s3/1"))
            .willReturn(okJson(Fixtures.read("label-studio/s3-storage.json"))));
    ls.stubFor(
        put(urlPathEqualTo("/api/webhooks/1"))
            .willReturn(okJson(Fixtures.read("label-studio/webhook.json"))));
  }

  @Test
  void rerunUpdatesTheStoredProjectAndMakesNothing() {
    stubUpdates();

    assertThat(setup.ensure(DATASET, OptionalLong.of(1))).isEqualTo(1);

    // By its ID, not its title: a renamed project gets its title back, and keeps the annotators'
    // labels.
    ls.verify(0, getRequestedFor(urlPathEqualTo("/api/projects")));
    ls.verify(
        patchRequestedFor(urlPathEqualTo("/api/projects/1"))
            .withRequestBody(notContaining("label_config")));
    ls.verify(patchRequestedFor(urlPathEqualTo("/api/storages/s3/1")));
    ls.verify(putRequestedFor(urlPathEqualTo("/api/webhooks/1")));
    ls.verify(0, postRequestedFor(anyUrl()));
  }

  @Test
  void storedProjectGoneIsFoundByTitle() {
    stubUpdates();
    ls.stubFor(
        patch(urlPathEqualTo("/api/projects/9"))
            .willReturn(
                notFound()
                    .withHeader("Content-Type", "application/json")
                    .withBody(Fixtures.read("label-studio/error-404.json"))));

    assertThat(setup.ensure(DATASET, OptionalLong.of(9))).isEqualTo(1);

    ls.verify(patchRequestedFor(urlPathEqualTo("/api/projects/1")));
    ls.verify(0, postRequestedFor(anyUrl()));
  }
}
