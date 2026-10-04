package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TranscriptNotFoundException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VideoTranscriptExtractionAdapterTest {
  private static final String TRACK_JSON =
      "{\"events\":[{\"segs\":[{\"utf8\":\"Hola \"},{\"utf8\":\"mundo\"}]}]}";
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
    VideoCaptionParser parser = new VideoCaptionParser(new ObjectMapper());
    adapter =
        new VideoTranscriptExtractionAdapter(
            TIMEOUT_MS, MAX_BODY_BYTES, parser, OutboundUrlGuard.DestinationPolicy.ANY);
    strictAdapter = new VideoTranscriptExtractionAdapter(TIMEOUT_MS, MAX_BODY_BYTES, parser);
    smallBodyAdapter =
        new VideoTranscriptExtractionAdapter(
            TIMEOUT_MS, TINY_BODY_BYTES, parser, OutboundUrlGuard.DestinationPolicy.ANY);
  }

  private String pageWithTrack(String trackUrl) {
    return "{\"captionTracks\":[{\"kind\":\"asr\",\"baseUrl\":\"" + trackUrl + "\"}]}";
  }

  @Test
  void downloadsThePageAndTheTrackAndDecodesTheTranscript() {
    wireMock.stubFor(
        get(urlEqualTo("/watch"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(pageWithTrack(wireMock.baseUrl() + "/api/timedtext"))));
    wireMock.stubFor(
        get(urlEqualTo("/api/timedtext?fmt=json3")).willReturn(aResponse().withStatus(200).withBody(TRACK_JSON)));

    assertThat(adapter.extractTranscript(wireMock.baseUrl() + "/watch")).isEqualTo("Hola mundo");
  }

  @Test
  void rejectsAVideoUrlPointingToTheCloudMetadataService() {
    assertThatThrownBy(() -> strictAdapter.extractTranscript("http://169.254.169.254/latest/"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void rejectsAPageLargerThanTheConfiguredBodyLimit() {
    // El tope se aplica sobre los bytes realmente leídos del stream, no sobre el
    // Content-Length que declara el origen: un cuerpo gigante no puede agotar la
    // memoria del worker aun cuando el servidor lo mande completo.
    wireMock.stubFor(
        get(urlEqualTo("/watch-enorme"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody("x".repeat(TINY_BODY_BYTES + 1))));

    assertThatThrownBy(() -> smallBodyAdapter.extractTranscript(wireMock.baseUrl() + "/watch-enorme"))
        .isInstanceOf(TranscriptNotFoundException.class)
        .hasRootCauseMessage("La transcripción supera el tamaño máximo permitido");
  }

  @Test
  void rejectsASecondOrderAttackThroughTheTrackUrlInTheHtml() {
    wireMock.stubFor(
        get(urlEqualTo("/watch-malicioso"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(pageWithTrack("http://169.254.169.254/latest/meta-data/"))));

    assertThatThrownBy(() -> strictAdapter.extractTranscript(wireMock.baseUrl() + "/watch-malicioso"))
        .isInstanceOf(TranscriptNotFoundException.class);

    wireMock.verify(0, getRequestedFor(urlEqualTo("/latest/meta-data/")));
  }

  @Test
  void rejectsARedirectOfTheTrackToThePrivateNetwork() {
    wireMock.stubFor(
        get(urlEqualTo("/watch-redirect"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(pageWithTrack(wireMock.baseUrl() + "/api/redirect"))));
    wireMock.stubFor(
        get(urlEqualTo("/api/redirect?fmt=json3"))
            .willReturn(aResponse().withStatus(302).withHeader("Location", "http://10.0.0.5/internal")));

    assertThatThrownBy(() -> strictAdapter.extractTranscript(wireMock.baseUrl() + "/watch-redirect"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void aMissingTrackIsPermanent() {
    wireMock.stubFor(
        get(urlEqualTo("/watch-sin-pista"))
            .willReturn(aResponse().withStatus(200).withBody("{\"captionTracks\":[]}")));

    assertThatThrownBy(() -> adapter.extractTranscript(wireMock.baseUrl() + "/watch-sin-pista"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void a404OnTheTrackIsPermanent() {
    wireMock.stubFor(
        get(urlEqualTo("/watch-sin-subtitulos"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(pageWithTrack(wireMock.baseUrl() + "/api/ausente"))));
    wireMock.stubFor(
        get(urlEqualTo("/api/ausente?fmt=json3")).willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(() -> adapter.extractTranscript(wireMock.baseUrl() + "/watch-sin-subtitulos"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void a500OnTheTrackPropagatesSoTheJobIsRetried() {
    wireMock.stubFor(
        get(urlEqualTo("/watch-caido"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(pageWithTrack(wireMock.baseUrl() + "/api/inestable"))));
    wireMock.stubFor(
        get(urlEqualTo("/api/inestable?fmt=json3")).willReturn(aResponse().withStatus(500)));

    assertThatThrownBy(() -> adapter.extractTranscript(wireMock.baseUrl() + "/watch-caido"))
        .isInstanceOf(org.springframework.web.client.RestClientResponseException.class);
  }

  @Test
  void followsARedirectThatStaysPublic() {
    wireMock.stubFor(
        get(urlEqualTo("/watch-ok"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(pageWithTrack(wireMock.baseUrl() + "/api/redirigido"))));
    wireMock.stubFor(
        get(urlEqualTo("/api/redirigido?fmt=json3"))
            .willReturn(aResponse().withStatus(302).withHeader("Location", "/api/final?fmt=json3")));
    wireMock.stubFor(
        get(urlEqualTo("/api/final?fmt=json3")).willReturn(aResponse().withStatus(200).withBody(TRACK_JSON)));

    assertThat(adapter.extractTranscript(wireMock.baseUrl() + "/watch-ok")).isEqualTo("Hola mundo");
  }

  @Test
  void rejectsARedirectWithoutLocation() {
    wireMock.stubFor(
        get(urlEqualTo("/watch-sin-location"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(pageWithTrack(wireMock.baseUrl() + "/api/sin-location"))));
    wireMock.stubFor(
        get(urlEqualTo("/api/sin-location?fmt=json3")).willReturn(aResponse().withStatus(302)));

    assertThatThrownBy(() -> adapter.extractTranscript(wireMock.baseUrl() + "/watch-sin-location"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }

  @Test
  void anEmptyTranscriptIsPermanent() {
    wireMock.stubFor(
        get(urlEqualTo("/watch-vacio"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody(pageWithTrack(wireMock.baseUrl() + "/api/vacia"))));
    wireMock.stubFor(
        get(urlEqualTo("/api/vacia?fmt=json3"))
            .willReturn(aResponse().withStatus(200).withBody("{\"events\":[]}")));

    assertThatThrownBy(() -> adapter.extractTranscript(wireMock.baseUrl() + "/watch-vacio"))
        .isInstanceOf(TranscriptNotFoundException.class);
  }
}