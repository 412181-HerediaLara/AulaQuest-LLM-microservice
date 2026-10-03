package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlExtractionException;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HtmlExtractionAdapterTest {
  private static WireMockServer wireMock;
  private final HtmlExtractionAdapter adapter = new HtmlExtractionAdapter(5000, 10 * 1024 * 1024);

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
  void a404IsPermanent() {
    wireMock.stubFor(get(urlEqualTo("/missing")).willReturn(aResponse().withStatus(404)));

    assertThatThrownBy(() -> adapter.extractMainText(wireMock.baseUrl() + "/missing"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 404);
  }

  @Test
  void rejectsNonHttpSchemes() {
    assertThatThrownBy(() -> adapter.extractMainText("file:///etc/passwd"))
        .isInstanceOf(HtmlExtractionException.class)
        .hasFieldOrPropertyWithValue("status", 400);
  }
}
