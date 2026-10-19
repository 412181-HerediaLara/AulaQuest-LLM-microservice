package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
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
      "{\"playabilityStatus\":{\"status\":\"OK\"},"
          + "\"captions\":{\"playerCaptionsTracklistRenderer\":{\"captionTracks\":["
          + "{\"kind\":\"asr\",\"baseUrl\":\"https://www.youtube.com/api/timedtext?v=x\"}]}}}";
  private static final String NO_TRACKS = "{\"playabilityStatus\":{\"status\":\"OK\"}}";
  private static final String LOGIN_REQUIRED =
      "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\"}}";
  private static final String UNPLAYABLE = "{\"playabilityStatus\":{\"status\":\"UNPLAYABLE\"}}";
  private static final String WATCH_WITH_KEY =
      "var y = {\"INNERTUBE_API_KEY\":\"fresh-key\"};";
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
    client = clientWith(wireMock.baseUrl(), "configured-key", OutboundUrlGuard.DestinationPolicy.ANY);
  }

  private YouTubeInnertubeClient clientWith(
      String baseUrl, String key, OutboundUrlGuard.DestinationPolicy policy) {
    return new YouTubeInnertubeClient(
        new ObjectMapper(), baseUrl, key, "20.10.38", TIMEOUT_MS, policy);
  }

  private YouTubeInnertubeClient clientWithRedirects(String baseUrl, String key, int maxRedirects) {
    return new YouTubeInnertubeClient(
        new ObjectMapper(),
        baseUrl,
        key,
        "20.10.38",
        TIMEOUT_MS,
        maxRedirects,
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
    wireMock.stubFor(get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(200).withBody(WATCH_WITH_KEY)));

    assertThat(client.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
  }

  @Test
  void aPlayablePlayerWithoutTracksIsPermanent() {
    stubPlayer(200, NO_TRACKS);

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aLoginRequiredPlayerIsTransient() {
    // 200 con "confirma que no sos un bot": bloqueo del proveedor, no video sin CC.
    stubPlayer(200, LOGIN_REQUIRED);

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void aBotCheckWithAnErrorScreenIsTransient() {
    // Payload realista: el errorScreen trae "playerErrorMessageRenderer", que no debe
    // confundirse con una restricción de edad ("age" dentro de "message").
    stubPlayer(
        200,
        "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
            + "\"reason\":\"Sign in to confirm you're not a bot\","
            + "\"errorScreen\":{\"playerErrorMessageRenderer\":{\"reason\":"
            + "{\"simpleText\":\"Sign in to confirm you're not a bot\"}}}}}");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void anAgeRestrictedVideoIsPermanent() {
    stubPlayer(
        200,
        "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
            + "\"reason\":\"Sign in to confirm your age\"}}");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aBadRequestFromThePlayerIsPermanent() {
    stubPlayer(400, "");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void anUnplayableStatusIsPermanent() {
    // Un video no disponible no se arregla reintentando.
    stubPlayer(200, UNPLAYABLE);

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void anErrorStatusIsPermanent() {
    stubPlayer(200, "{\"playabilityStatus\":{\"status\":\"ERROR\"}}");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aNonJsonPlayerBodyIsTransient() {
    stubPlayer(200, "no es json");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void anEmptyPlayerBodyIsTransient() {
    stubPlayer(200, "");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void aPersistentKeyRejectionIsTransient() {
    // La key rotó o está mal: es de plataforma, no del video (no INVALID_FILE).
    stubPlayer(403, "");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void aPrivateVideoIsPermanent() {
    stubPlayer(
        200,
        "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\","
            + "\"reason\":\"This video is private\"}}");

    assertThatThrownBy(() -> client.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aRejectedKeyIsRereadFromTheWatch() {
    // Clave sin configurar: se lee del watch (1ª), el player la rechaza, se
    // invalida la caché y se vuelve a leer (2ª) antes de reintentar.
    YouTubeInnertubeClient withoutKey =
        clientWith(wireMock.baseUrl(), "", OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(
        post(urlPathEqualTo(PLAYER_PATH))
            .inScenario("rotate")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(403))
            .willSetStateTo("retry"));
    wireMock.stubFor(
        post(urlPathEqualTo(PLAYER_PATH))
            .inScenario("rotate")
            .whenScenarioStateIs("retry")
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(TRACKS)));
    wireMock.stubFor(
        get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(200).withBody(WATCH_WITH_KEY)));

    assertThat(withoutKey.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
    wireMock.verify(2, getRequestedFor(urlPathEqualTo(WATCH_PATH)));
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

  @Test
  void buildsTheKeyFromTheWatchWhenNoKeyIsConfigured() {
    YouTubeInnertubeClient withoutKey =
        clientWith(wireMock.baseUrl(), "", OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(200).withBody(WATCH_WITH_KEY)));
    stubPlayer(200, TRACKS);

    assertThat(withoutKey.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
    wireMock.verify(postRequestedFor(urlPathEqualTo(PLAYER_PATH)));
  }

  @Test
  void cachesTheWatchApiKeyAcrossCalls() {
    YouTubeInnertubeClient withoutKey =
        clientWith(wireMock.baseUrl(), "", OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(200).withBody(WATCH_WITH_KEY)));
    stubPlayer(200, TRACKS);

    withoutKey.fetchCaptionTracks(VIDEO_ID, "es");
    withoutKey.fetchCaptionTracks(VIDEO_ID, "es");

    // La key se lee una sola vez del watch y se reusa.
    wireMock.verify(1, getRequestedFor(urlPathEqualTo(WATCH_PATH)));
  }

  @Test
  void withoutAWatchKeyThePlayerRunsWithoutAKey() {
    YouTubeInnertubeClient withoutKey =
        clientWith(wireMock.baseUrl(), "", OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(
        get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(200).withBody("sin key")));
    stubPlayer(200, TRACKS);

    assertThat(withoutKey.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
    wireMock.verify(postRequestedFor(urlPathEqualTo(PLAYER_PATH)).withoutQueryParam("key"));
  }

  @Test
  void followsTheWatchRedirectAndReadsTheKeyFromTheMobilePage() {
    YouTubeInnertubeClient withoutKey =
        clientWith(wireMock.baseUrl(), "", OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(
        get(urlPathEqualTo(WATCH_PATH))
            .willReturn(
                aResponse()
                    .withStatus(302)
                    .withHeader("Location", "/m" + WATCH_PATH + "?v=" + VIDEO_ID)));
    wireMock.stubFor(
        get(urlPathEqualTo("/m" + WATCH_PATH))
            .willReturn(aResponse().withStatus(200).withBody(WATCH_WITH_KEY)));
    stubPlayer(200, TRACKS);

    assertThat(withoutKey.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
    wireMock.verify(getRequestedFor(urlPathEqualTo("/m" + WATCH_PATH)));
    wireMock.verify(
        postRequestedFor(urlPathEqualTo(PLAYER_PATH)).withQueryParam("key", equalTo("fresh-key")));
  }

  @Test
  void stopsAtTheConfiguredNumberOfWatchRedirects() {
    YouTubeInnertubeClient withoutKey = clientWithRedirects(wireMock.baseUrl(), "", 1);
    wireMock.stubFor(
        get(urlPathEqualTo(WATCH_PATH))
            .willReturn(
                aResponse()
                    .withStatus(302)
                    .withHeader("Location", WATCH_PATH + "?v=" + VIDEO_ID)));
    stubPlayer(200, TRACKS);

    assertThat(withoutKey.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
    // Con max-redirects=1 se emiten 2 GET (hop 0 y 1) y luego se corta sin key.
    wireMock.verify(2, getRequestedFor(urlPathEqualTo(WATCH_PATH)));
    wireMock.verify(postRequestedFor(urlPathEqualTo(PLAYER_PATH)).withoutQueryParam("key"));
  }

  @Test
  void aNegativeNumberOfRedirectsBehavesAsZero() {
    YouTubeInnertubeClient withoutKey = clientWithRedirects(wireMock.baseUrl(), "", -1);
    wireMock.stubFor(
        get(urlPathEqualTo(WATCH_PATH))
            .willReturn(
                aResponse()
                    .withStatus(302)
                    .withHeader("Location", WATCH_PATH + "?v=" + VIDEO_ID)));
    stubPlayer(200, TRACKS);

    assertThat(withoutKey.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
    // El tope negativo se normaliza a 0: una sola petición, sin seguir el redirect.
    wireMock.verify(1, getRequestedFor(urlPathEqualTo(WATCH_PATH)));
    wireMock.verify(postRequestedFor(urlPathEqualTo(PLAYER_PATH)).withoutQueryParam("key"));
  }

  @Test
  void aRedirectWithoutLocationIsIgnoredAndThePlayerRunsWithoutAKey() {
    YouTubeInnertubeClient withoutKey =
        clientWith(wireMock.baseUrl(), "", OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(302)));
    stubPlayer(200, TRACKS);

    assertThat(withoutKey.fetchCaptionTracks(VIDEO_ID, "es").isArray()).isTrue();
    wireMock.verify(postRequestedFor(urlPathEqualTo(PLAYER_PATH)).withoutQueryParam("key"));
  }

  @Test
  void withoutAWatchKeyATooManyRequestsFromThePlayerIsTransient() {
    YouTubeInnertubeClient withoutKey =
        clientWith(wireMock.baseUrl(), "", OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(
        get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(200).withBody("sin key")));
    stubPlayer(429, "");

    assertThatThrownBy(() -> withoutKey.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void withoutAWatchKeyAPlayerNotFoundIsPermanent() {
    YouTubeInnertubeClient withoutKey =
        clientWith(wireMock.baseUrl(), "", OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(
        get(urlPathEqualTo(WATCH_PATH)).willReturn(aResponse().withStatus(200).withBody("sin key")));
    stubPlayer(404, "");

    assertThatThrownBy(() -> withoutKey.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aNetworkFailureIsTransient() {
    YouTubeInnertubeClient unreachable =
        clientWith("http://127.0.0.1:1", "configured-key", OutboundUrlGuard.DestinationPolicy.ANY);

    assertThatThrownBy(() -> unreachable.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void anOutOfContractBaseUrlIsNotTransient() {
    // Un rechazo del guard de SSRF no es un bloqueo del proveedor: no se reintenta.
    YouTubeInnertubeClient strict =
        clientWith(wireMock.baseUrl(), "configured-key", OutboundUrlGuard.DestinationPolicy.PUBLIC_ONLY);

    assertThatThrownBy(() -> strict.fetchCaptionTracks(VIDEO_ID, "es"))
        .isInstanceOf(IllegalArgumentException.class)
        .isNotInstanceOf(TranscriptBlockedException.class);
  }
}
