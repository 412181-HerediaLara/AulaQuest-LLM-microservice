package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class YouTubeInnertubeClientTest {
  private static final String VIDEO_ID = "0IxXZPJA3mU";
  private static final String PLAYER_PATH = "/youtubei/v1/player";
  private static final String WATCH_PATH = "/watch";
  private static final String TRACKS =
      "{\"captions\":{\"playerCaptionsTracklistRenderer\":{\"captionTracks\":["
          + "{\"kind\":\"asr\",\"baseUrl\":\"https://www.youtube.com/api/timedtext?v=x\"}]}}}";
  private static final int TIMEOUT_MS = 5000;
  private static WireMockServer wireMock;
  private YouTubeInnertubeClient client;

  @BeforeAll
  static void startServer() {
    wireMock = new WireMockServer(options().dynamicPort());
    wireMock.start();
  }

  @AfterAll
  static void stopServer() {
    wireMock.stop();
  }

  @BeforeEach
  void setUp() {
    wireMock.resetAll();
    client =
        new YouTubeInnertubeClient(
            new ObjectMapper(),
            wireMock.baseUrl(),
            "configured-key",
            "20.10.38",
            TIMEOUT_MS,
            OutboundUrlGuard.DestinationPolicy.ANY);
  }

  private void stubPlayer(int status, String body) {
    wireMock.stubFor(
        post(urlPathEqualTo(PLAYER_PATH))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader("Content-Type", "application/json")
                    .withBody(body)));
  }

  @Test
  void returnsTheCaptionTracksOfThePlayer() {
    stubPlayer(200, TRACKS);

    assertThat(client.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
  }

  @Test
  void sendsThePreferredLanguage() {
    stubPlayer(200, TRACKS);

    client.fetchCaptionTracks(VIDEO_ID, "es");

    wireMock.verify(
        postRequestedFor(urlPathEqualTo(PLAYER_PATH)).withHeader("Accept-Language", equalTo("es")));
  }

  @Test
  void fallsBackToTheWatchApiKeyWhenThePlayerRejectsTheConfiguredOne() {
    wireMock.stubFor(
        post(urlPathEqualTo(PLAYER_PATH))
            .inScenario("key")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(403))
            .willSetStateTo("retry"));
    wireMock.stubFor(
        post(urlPathEqualTo(PLAYER_PATH))
            .inScenario("key")
            .whenScenarioStateIs("retry")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(TRACKS)));
    wireMock.stubFor(
        get(urlPathEqualTo(WATCH_PATH))
            .willReturn(
                aResponse().withStatus(200).withBody("var y = {\"INNERTUBE_API_KEY\":\"fresh-key\"};")));

    assertThat(client.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
  }

  @Test
  void aPlayerWithoutTracksAndWithoutWatchKeyIsPermanent() {
    stubPlayer(200, "{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\"}}");
    wireMock.stubFor(get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(200)));

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aNonJsonPlayerBodyIsPermanent() {
    stubPlayer(200, "no es json");
    wireMock.stubFor(get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aTooManyRequestsResponseIsTransient() {
    stubPlayer(429, "");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void aServerErrorIsTransient() {
    stubPlayer(500, "");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }
}
