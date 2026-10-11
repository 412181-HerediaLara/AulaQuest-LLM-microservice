package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadException;
import com.github.tomakehurst.wiremock.WireMockServer;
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

  @Test
  void downloadsTheObjectFromThePresignedUrl() {
    byte[] pdf = "%PDF-1.7 contenido".getBytes();
    wireMock.stubFor(
        get(urlEqualTo("/object")).willReturn(aResponse().withStatus(200).withBody(pdf)));

    byte[] body = adapter(1024 * 1024).download(wireMock.baseUrl() + "/object", "tp", "req");

    assertThat(body).isEqualTo(pdf);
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

    assertThatThrownBy(() -> adapter(1024).download(wireMock.baseUrl() + "/empty", null, null))
        .isInstanceOf(ObjectDownloadException.class)
        .hasFieldOrPropertyWithValue("status", 0);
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
}
