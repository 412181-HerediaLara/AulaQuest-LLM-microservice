package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PresignedObjectDownloadAdapterTest {
  private static WireMockServer wireMock;
  private static String allowedHost;

  @BeforeAll
  static void startServer() {
    wireMock = new WireMockServer(options().dynamicPort());
    wireMock.start();
    // La allowlist admite el almacenamiento aunque escuche en loopback (T18).
    allowedHost = "localhost:" + wireMock.port();
  }

  @AfterAll
  static void stopServer() {
    wireMock.stop();
  }

  @BeforeEach
  void resetStubs() {
    wireMock.resetAll();
  }

  private static PresignedObjectDownloadAdapter adapter(long maxBytes) {
    return new PresignedObjectDownloadAdapter(allowedHost, 5000, maxBytes);
  }

  private static PresignedObjectDownloadAdapter adapter(long timeoutMs, long maxBytes) {
    return new PresignedObjectDownloadAdapter(allowedHost, timeoutMs, maxBytes);
  }

  @Test
  void stalledResponseBodyIsClosedAtTheDeadline() {
    wireMock.stubFor(get(urlEqualTo("/stalled"))
        .willReturn(aResponse().withStatus(200).withBody("body that never arrives in time")
            .withChunkedDribbleDelay(2, 5000)));
    long start = System.nanoTime();
    assertThatThrownBy(() -> adapter(200, 1024).download(wireMock.baseUrl() + "/stalled", null, null))
        .isInstanceOf(ObjectDownloadException.class);
    assertThat(java.time.Duration.ofNanos(System.nanoTime() - start)).isLessThan(java.time.Duration.ofSeconds(3));
  }

  @Test
  void downloadsTheObjectFromThePresignedUrl() {
    byte[] pdf = "%PDF-1.7 contenido".getBytes();
    wireMock.stubFor(
        get(urlEqualTo("/object")).willReturn(aResponse().withStatus(200).withBody(pdf)));

    DownloadedObject body =
        adapter(1024 * 1024).download(wireMock.baseUrl() + "/object", "tp", "req");

    assertThat(body.bytes()).isEqualTo(pdf);
  }

  @Test
  void theSha256IsComputedWhileReadingTheBody() throws Exception {
    // Más grande que un bloque de lectura: el digest tiene que cubrir todos.
    byte[] pdf = ("%PDF-1.7 " + "x".repeat(20_000)).getBytes(StandardCharsets.UTF_8);
    wireMock.stubFor(
        get(urlEqualTo("/object")).willReturn(aResponse().withStatus(200).withBody(pdf)));

    DownloadedObject body =
        adapter(1024 * 1024).download(wireMock.baseUrl() + "/object", null, null);

    assertThat(body.sha256())
        .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf)));
  }

  @Test
  void aRejectedStatusIsReportedWithItsHttpCode() {
    wireMock.stubFor(get(urlEqualTo("/gone")).willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(() -> adapter(1024).download(wireMock.baseUrl() + "/gone", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 404);
  }

  @Test
  void aHostOutsideTheAllowlistIsRejectedBeforeSending() {
    var strict = new PresignedObjectDownloadAdapter("", 5000, 1024);

    assertThatThrownBy(() -> strict.download(wireMock.baseUrl() + "/object", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }

  @Test
  void anOversizedBodyIsRejected() {
    wireMock.stubFor(
        get(urlEqualTo("/big"))
            .willReturn(aResponse().withStatus(200).withBody("%PDF-1.7 contenido grande")));

    assertThatThrownBy(() -> adapter(5).download(wireMock.baseUrl() + "/big", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 413);
  }

  @Test
  void anEmptyBodyIsRejected() {
    wireMock.stubFor(get(urlEqualTo("/empty")).willReturn(aResponse().withStatus(200)));

    // Vacío es un archivo inválido y permanente (#7607), no un fallo de red.
    assertThatThrownBy(() -> adapter(1024).download(wireMock.baseUrl() + "/empty", null, null))
        .isInstanceOfSatisfying(
            MaterialRejectionException.class, e -> assertThat(e.code()).isEqualTo("INVALID_FILE"));
  }

  @Test
  void aNonHttpUrlIsRejected() {
    assertThatThrownBy(() -> adapter(1024).download("file:///etc/passwd", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }

  @Test
  void aNullUrlIsRejected() {
    assertThatThrownBy(() -> adapter(1024).download(null, null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }

  @Test
  void aRedirectIsNotFollowed() {
    // Un almacenamiento no redirige legítimamente; seguir el 3xx podría llevar la
    // petición a otro host. El adapter corta con el status del redirect.
    wireMock.stubFor(
        get(urlEqualTo("/redir"))
            .willReturn(
                aResponse().withStatus(302).withHeader("Location", wireMock.baseUrl() + "/target")));

    assertThatThrownBy(() -> adapter(1024).download(wireMock.baseUrl() + "/redir", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 302);
  }

  @Test
  void aConnectionRefusedIsReportedAsNetworkFailure() throws Exception {
    int freePort;
    try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
      freePort = socket.getLocalPort();
    }
    var reachingNowhere =
        new PresignedObjectDownloadAdapter("localhost:" + freePort, 2000, 1024);

    assertThatThrownBy(
            () -> reachingNowhere.download("http://localhost:" + freePort + "/f.pdf", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 0);
  }

  @Test
  void aTimeoutIsReportedAsNetworkFailure() {
    wireMock.stubFor(
        get(urlEqualTo("/slow"))
            .willReturn(aResponse().withStatus(200).withBody("%PDF-1.7").withFixedDelay(500)));

    assertThatThrownBy(() -> adapter(50, 1024).download(wireMock.baseUrl() + "/slow", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 0);
  }

  @Test
  void aDrippingBodyExceedingTheDeadlineIsAborted() {
    // El cuerpo llega de a poco (goteo): el deadline total corta la lectura.
    wireMock.stubFor(
        get(urlEqualTo("/drip"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withBody("%PDF-1.7 ".repeat(200))
                    .withChunkedDribbleDelay(10, 3000)));

    assertThatThrownBy(
            () -> adapter(100, 10L * 1024 * 1024).download(wireMock.baseUrl() + "/drip", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 0);
  }
}
