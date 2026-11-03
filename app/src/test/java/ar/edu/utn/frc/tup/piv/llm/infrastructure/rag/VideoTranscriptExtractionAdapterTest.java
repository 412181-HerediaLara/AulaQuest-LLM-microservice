package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptBlockedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import org.springframework.http.HttpStatus;

class VideoTranscriptExtractionAdapterTest {
  private static final String TRACK_JSON =
      "{\"events\":[{\"segs\":[{\"utf8\":\"Hola \"},{\"utf8\":\"mundo\"}]}]}";
  private static final String VIDEO_ID = "0IxXZPJA3mU";
  private static final String PLAYER_PATH = "/youtubei/v1/player";
  private static final int TIMEOUT_MS = 5000;
  private static final int MAX_BODY_BYTES = 26214400;
  private static final int TINY_BODY_BYTES = 32;
  private static WireMockServer wireMock;
  private VideoTranscriptExtractionAdapter adapter;
  private VideoTranscriptExtractionAdapter strictAdapter;
  private VideoTranscriptExtractionAdapter smallBodyAdapter;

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
    ObjectMapper mapper = new ObjectMapper();
    VideoCaptionParser parser = new VideoCaptionParser(mapper);
    YouTubeInnertubeClient innertube = innertubeClient(OutboundUrlGuard.DestinationPolicy.ANY);
    adapter =
        new VideoTranscriptExtractionAdapter(
            TIMEOUT_MS, MAX_BODY_BYTES, parser, innertube, OutboundUrlGuard.DestinationPolicy.ANY);
    strictAdapter =
        new VideoTranscriptExtractionAdapter(
            TIMEOUT_MS,
            MAX_BODY_BYTES,
            parser,
            innertube,
            OutboundUrlGuard.DestinationPolicy.PUBLIC_ONLY);
    smallBodyAdapter =
        new VideoTranscriptExtractionAdapter(
            TIMEOUT_MS, TINY_BODY_BYTES, parser, innertube, OutboundUrlGuard.DestinationPolicy.ANY);
  }

  private YouTubeInnertubeClient innertubeClient(OutboundUrlGuard.DestinationPolicy policy) {
    return new YouTubeInnertubeClient(
        new ObjectMapper(), wireMock.baseUrl(), "test-key", "20.10.38", TIMEOUT_MS, policy);
  }

  private String videoUrl() {
    return wireMock.baseUrl() + "/watch?v=" + VIDEO_ID;
  }

  private void stubPlayer(String body) {
    wireMock.stubFor(
        post(urlPathEqualTo(PLAYER_PATH))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(body)));
  }

  private String playerWithTracks(String trackUrl) {
    return "{\"playabilityStatus\":{\"status\":\"OK\"},"
        + "\"captions\":{\"playerCaptionsTracklistRenderer\":{\"captionTracks\":["
        + "{\"kind\":\"asr\",\"baseUrl\":\""
        + trackUrl
        + "\"}]}}}";
  }

  @Test
  void downloadsThePlayerAndTheTrackAndDecodesTheTranscript() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/timedtext"));
    wireMock.stubFor(
        get(urlEqualTo("/api/timedtext?fmt=json3"))
            .willReturn(aResponse().withStatus(200).withBody(TRACK_JSON)));

    assertThat(adapter.extractTranscript(videoUrl())).isEqualTo("Hola mundo");
  }

  @Test
  void replacesAPreviousFormatParameterWithJson3() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/timedtext?fmt=srv3"));
    wireMock.stubFor(
        get(urlEqualTo("/api/timedtext?fmt=json3"))
            .willReturn(aResponse().withStatus(200).withBody(TRACK_JSON)));

    assertThat(adapter.extractTranscript(videoUrl())).isEqualTo("Hola mundo");
    wireMock.verify(getRequestedFor(urlEqualTo("/api/timedtext?fmt=json3")));
  }

  @Test
  void rejectsAVideoUrlThatDoesNotExposeAYouTubeId() {
    assertThatThrownBy(() -> strictAdapter.extractTranscript("http://169.254.169.254/latest/"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void rejectsAPageLargerThanTheConfiguredBodyLimit() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/enorme"));
    wireMock.stubFor(
        get(urlEqualTo("/api/enorme?fmt=json3"))
            .willReturn(aResponse().withStatus(200).withBody("x".repeat(TINY_BODY_BYTES + 1))));

    assertThatThrownBy(() -> smallBodyAdapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class)
        .hasRootCauseMessage("La transcripción supera el tamaño máximo permitido");
  }

  @Test
  void rejectsATrackHostThatIsPublicButNotYouTube() {
    stubPlayer(playerWithTracks("https://example.com/api/timedtext"));

    assertThatThrownBy(() -> strictAdapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class)
        .hasRootCauseMessage("La pista de subtítulos no está en un host de YouTube");
  }

  @Test
  void rejectsATrackUrlPointingToTheCloudMetadataService() {
    stubPlayer(playerWithTracks("http://169.254.169.254/latest/meta-data/"));

    assertThatThrownBy(() -> strictAdapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class);

    wireMock.verify(0, getRequestedFor(urlEqualTo("/latest/meta-data/?fmt=json3")));
  }

  @Test
  void rejectsARedirectOfTheTrackToThePrivateNetwork() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/redirect"));
    wireMock.stubFor(
        get(urlEqualTo("/api/redirect?fmt=json3"))
            .willReturn(aResponse().withStatus(302).withHeader("Location", "http://10.0.0.5/internal")));

    assertThatThrownBy(() -> strictAdapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void rejectsRedirectFromYouTubeToAnotherPublicHost() {
    String track = "https://www.youtube.com/api/timedtext";
    stubPlayer(playerWithTracks(track));
    RestClient.Builder builder = RestClient.builder();
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server.expect(requestTo(track + "?fmt=json3"))
        .andRespond(withStatus(HttpStatus.FOUND).location(java.net.URI.create("https://example.com/track")));
    ReflectionTestUtils.setField(strictAdapter, "client", builder.build());

    assertThatThrownBy(() -> strictAdapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class)
        .hasRootCauseMessage("La pista de subtítulos no está en un host de YouTube");
    server.verify();
  }

  @Test
  void followsRedirectBetweenYouTubeHosts() {
    String track = "https://www.youtube.com/api/timedtext";
    String next = "https://m.youtube.com/api/final";
    stubPlayer(playerWithTracks(track));
    RestClient.Builder builder = RestClient.builder();
    MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    server.expect(requestTo(track + "?fmt=json3"))
        .andRespond(withStatus(HttpStatus.FOUND).location(java.net.URI.create(next)));
    server.expect(requestTo(next)).andRespond(withStatus(HttpStatus.OK).body(TRACK_JSON));
    ReflectionTestUtils.setField(strictAdapter, "client", builder.build());

    assertThat(strictAdapter.extractTranscript(videoUrl())).isEqualTo("Hola mundo");
    server.verify();
  }

  @Test
  void aMissingTrackIsPermanent() {
    stubPlayer("{\"playabilityStatus\":{\"status\":\"OK\"},\"captions\":{\"playerCaptionsTracklistRenderer\":{}}}");

    assertThatThrownBy(() -> adapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void a404OnTheTrackIsPermanent() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/ausente"));
    wireMock.stubFor(get(urlEqualTo("/api/ausente?fmt=json3")).willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(() -> adapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void a429OnTheTrackIsTransient() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/limitado"));
    wireMock.stubFor(get(urlEqualTo("/api/limitado?fmt=json3")).willReturn(aResponse().withStatus(429)));

    assertThatThrownBy(() -> adapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void a500OnTheTrackIsTransient() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/inestable"));
    wireMock.stubFor(get(urlEqualTo("/api/inestable?fmt=json3")).willReturn(aResponse().withStatus(500)));

    assertThatThrownBy(() -> adapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void anEmptyTrackBodyIsTransient() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/vacia"));
    wireMock.stubFor(
        get(urlEqualTo("/api/vacia?fmt=json3")).willReturn(aResponse().withStatus(200).withBody("")));

    assertThatThrownBy(() -> adapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptBlockedException.class);
  }

  @Test
  void followsARedirectThatStaysPublic() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/redirigido"));
    wireMock.stubFor(
        get(urlEqualTo("/api/redirigido?fmt=json3"))
            .willReturn(aResponse().withStatus(302).withHeader("Location", "/api/final?fmt=json3")));
    wireMock.stubFor(
        get(urlEqualTo("/api/final?fmt=json3"))
            .willReturn(aResponse().withStatus(200).withBody(TRACK_JSON)));

    assertThat(adapter.extractTranscript(videoUrl())).isEqualTo("Hola mundo");
  }

  @Test
  void rejectsARedirectWithoutLocation() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/sin-location"));
    wireMock.stubFor(get(urlEqualTo("/api/sin-location?fmt=json3")).willReturn(aResponse().withStatus(302)));

    assertThatThrownBy(() -> adapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void anEmptyTranscriptIsPermanent() {
    stubPlayer(playerWithTracks(wireMock.baseUrl() + "/api/sin-eventos"));
    wireMock.stubFor(
        get(urlEqualTo("/api/sin-eventos?fmt=json3"))
            .willReturn(aResponse().withStatus(200).withBody("{\"events\":[]}")));

    assertThatThrownBy(() -> adapter.extractTranscript(videoUrl()))
        .isInstanceOf(TranscriptNotFoundException.class);
  }
}
