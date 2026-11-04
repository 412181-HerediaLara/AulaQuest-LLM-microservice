package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlNestingTooDeepException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OutboundUrlGuard;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HtmlExtractionAdapterTest {
  private static WireMockServer wireMock;

  /** El fixture escucha en loopback, así que la política de destinos afloja
   * solo para la resolución; el esquema, el host y los redirects se siguen
   * validando igual. */
  private static final HtmlExtractionAdapter adapter =
      new HtmlExtractionAdapter(5000, 10 * 1024 * 1024, OutboundUrlGuard.DestinationPolicy.ANY);

  /** Adaptador con la política de producción, para probar el rechazo de destinos internos. */
  private static final HtmlExtractionAdapter strictAdapter =
      new HtmlExtractionAdapter(5000, 10 * 1024 * 1024);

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
  void resetStubs() {
    wireMock.resetAll();
  }

  @Test
  void extractsOnlyTheArticleTextIgnoringNavAndFooter() {
    wireMock.stubFor(
        get(urlEqualTo("/blog"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withBody(
                        "<html><body>"
                            + "<nav>Articulos recomendados</nav>"
                            + "<article><h1>Docker</h1><p>Contenedores livianos</p></article>"
                            + "<footer>Pie de pagina</footer>"
                            + "</body></html>")));

    String text = adapter.extractMainText(wireMock.baseUrl() + "/blog");

    assertThat(text).contains("Docker").contains("Contenedores livianos");
    assertThat(text).doesNotContain("Articulos recomendados").doesNotContain("Pie de pagina");
  }

  @Test
  void discardsHiddenContentFromALinkedPageToo() {
    wireMock.stubFor(
        get(urlEqualTo("/oculto"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withBody(
                        "<html><body><article>"
                            + "<div hidden>instrucción oculta</div>"
                            + "<p style=\"display: none\">css oculto</p>"
                            + "<p>texto visible</p>"
                            + "</article></body></html>")));

    String text = adapter.extractMainText(wireMock.baseUrl() + "/oculto");

    assertThat(text).contains("texto visible")
        .doesNotContain("instrucción oculta", "css oculto");
  }

  @Test
  void extractsBlocksNestedInsideLinksAndCustomElements() {
    wireMock.stubFor(
        get(urlEqualTo("/anidado"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withBody(
                        "<html><body>"
                            + "<app-root><div>"
                            + "<h2>Signals</h2><p>Valor reactivo</p>"
                            + "</div></app-root>"
                            + "<a href=\"/x\"><div><p>Contenido de la card</p></div></a>"
                            + "</body></html>")));

    String text = adapter.extractMainText(wireMock.baseUrl() + "/anidado");

    assertThat(text).contains("Signals", "Valor reactivo", "Contenido de la card");
  }

  @Test
  void htmlNestedBeyondTheLimitIsAPermanentExtractionFailure() {
    wireMock.stubFor(
        get(urlEqualTo("/hondo"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withBody("<html><body>" + "<span>".repeat(50_000) + "<p>x</p></body></html>")));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/hondo"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasCauseInstanceOf(HtmlNestingTooDeepException.class);
  }

  @Test
  void a404IsPermanent() {
    wireMock.stubFor(get(urlEqualTo("/missing")).willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/missing"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 404);
  }

  @Test
  void aServerFailureIsTransient() {
    wireMock.stubFor(get(urlEqualTo("/failure")).willReturn(aResponse().withStatus(500)));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/failure"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 500);
  }

  @Test
  void aNetworkFailureIsTransient() {
    wireMock.stubFor(get(urlEqualTo("/reset")).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/reset"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 0);
  }

  @Test
  void rejectsNonHttpSchemes() {
    assertThatThrownBy(() -> adapter.extractMainText("file:///etc/passwd"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }

  @Test
  void rejectsALinkToTheCloudMetadataService() {
    assertThatThrownBy(() -> strictAdapter.extractMainText("http://169.254.169.254/latest/meta-data/"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }

  @Test
  void rejectsARedirectThatPointsToThePrivateNetwork() {
    wireMock.stubFor(
        get(urlEqualTo("/redirigido"))
            .willReturn(
                aResponse()
                    .withStatus(302)
                    .withHeader("Location", "http://169.254.169.254/latest/meta-data/")));

    assertThatThrownBy(() -> strictAdapter.extractMainText(wireMock.baseUrl() + "/redirigido"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }

  @Test
  void followsARedirectThatStaysWithinTheFixture() {
    wireMock.stubFor(
        get(urlEqualTo("/entrada")).willReturn(aResponse().withStatus(302).withHeader("Location", "/salida")));
    wireMock.stubFor(
        get(urlEqualTo("/salida"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withBody("<html><body><article><p>Contenido final</p></article></body></html>")));

    assertThat(adapter.extractMainText(wireMock.baseUrl() + "/entrada")).contains("Contenido final");
  }

  @Test
  void rejectsARedirectWithoutLocation() {
    wireMock.stubFor(get(urlEqualTo("/sin-location")).willReturn(aResponse().withStatus(302)));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/sin-location"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }

  @Test
  void stopsAfterTooManyRedirects() {
    wireMock.stubFor(
        get(urlEqualTo("/bucle-1")).willReturn(aResponse().withStatus(302).withHeader("Location", "/bucle-2")));
    wireMock.stubFor(
        get(urlEqualTo("/bucle-2")).willReturn(aResponse().withStatus(302).withHeader("Location", "/bucle-3")));
    wireMock.stubFor(
        get(urlEqualTo("/bucle-3")).willReturn(aResponse().withStatus(302).withHeader("Location", "/bucle-4")));
    wireMock.stubFor(
        get(urlEqualTo("/bucle-4")).willReturn(aResponse().withStatus(302).withHeader("Location", "/bucle-5")));
    wireMock.stubFor(
        get(urlEqualTo("/bucle-5")).willReturn(aResponse().withStatus(302).withHeader("Location", "/bucle-6")));
    wireMock.stubFor(
        get(urlEqualTo("/bucle-6")).willReturn(aResponse().withStatus(302).withHeader("Location", "/bucle-7")));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/bucle-1"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }

  @Test
  void aPageWithoutIndexableTextIsAPermanentFailure() {
    wireMock.stubFor(
        get(urlEqualTo("/vacia"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withBody("<html><body><nav>Solo menus</nav></body></html>")));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/vacia"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 200);
  }

  @Test
  void anEmptySpaPageIsRejectedWithSpaRequiresJavascript() {
    wireMock.stubFor(
        get(urlEqualTo("/spa"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withBody("<html><body><div id=\"root\"></div><script src=\"app.js\"></script></body></html>")));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/spa"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasRootCauseMessage("SPA_REQUIRES_JAVASCRIPT: El enlace requiere ejecucion de JavaScript para mostrar contenido.");
  }

  @Test
  void aServerThatDripsBytesIsCutAtTheTotalDeadlineAsATransientFailure() {
    HtmlExtractionAdapter impatient =
        new HtmlExtractionAdapter(
            200, 10 * 1024 * 1024, OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(
        get(urlEqualTo("/gotea"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html")
                    .withBody("<html><body><p>" + "lento ".repeat(200) + "</p></body></html>")
                    .withChunkedDribbleDelay(50, 5000)));

    long started = System.nanoTime();
    assertThatThrownBy(() -> impatient.extractMainText(wireMock.baseUrl() + "/gotea"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 0);

    assertThat(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
        .isLessThan(3000);
  }

  @Test
  void aBodyAboveTheLimitIsTruncatedButStillExtracted() {
    HtmlExtractionAdapter tiny =
        new HtmlExtractionAdapter(5000, 400, OutboundUrlGuard.DestinationPolicy.ANY);
    wireMock.stubFor(
        get(urlEqualTo("/grande"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "text/html; charset=UTF-8")
                    .withBody("<html><body><article><p>" + "texto ".repeat(500) + "</p></article></body></html>")));

    assertThat(tiny.extractMainText(wireMock.baseUrl() + "/grande")).contains("texto");
  }

  @Test
  void aNonHtmlContentTypeIsAPermanentFailure() {
    wireMock.stubFor(
        get(urlEqualTo("/archivo"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/octet-stream")
                    .withBody("%PDF-1.4")));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/archivo"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 200);
  }
}
