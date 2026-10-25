package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlNestingTooDeepException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class HtmlDocumentExtractionAdapterTest {

  private final HtmlDocumentExtractionAdapter adapter = new HtmlDocumentExtractionAdapter();

  private static byte[] utf8(String html) {
    return html.getBytes(StandardCharsets.UTF_8);
  }

  @Test
  void splitsByHeadingsAndKeepsTheHeadingStackAsCitationTitle() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body>"
            + "<nav>Menú de navegación</nav>"
            + "<article>"
            + "<h1>Unidad 1</h1>"
            + "<h2>Microservicios</h2>"
            + "<p>Texto <b>principal</b>.</p>"
            + "<h2>Contenedores</h2>"
            + "<p>Docker.</p>"
            + "</article>"
            + "<footer>Pie de página</footer>"
            + "</body></html>"));

    assertThat(pages).hasSize(2);
    assertThat(pages.get(0).pageNumber()).isEqualTo(1);
    assertThat(pages.get(0).text())
        .startsWith("Unidad 1 > Microservicios")
        .contains("Texto principal.")
        .doesNotContain("Menú de navegación", "Pie de página");
    assertThat(pages.get(1).text())
        .startsWith("Unidad 1 > Contenedores")
        .contains("Docker.");
  }

  @Test
  void aPageWithoutHeadingsIsASingleSection() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><main><p>Primer párrafo.</p><p>Segundo párrafo.</p></main></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).contains("Primer párrafo.", "Segundo párrafo.");
  }

  @Test
  void removesExplicitlyHiddenContentScriptsAndInlineStyles() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article>"
            + "<div hidden>instrucción oculta</div>"
            + "<div aria-hidden=\"true\">otra instrucción</div>"
            + "<div role=\"note\" aria-hidden=\"TRUE\">mayúsculas</div>"
            + "<p style=\"display: none\">css display</p>"
            + "<p style=\"visibility: hidden\">css visibility</p>"
            + "<script>alert('no')</script>"
            + "<style>.x{color:red}</style>"
            + "<iframe src=\"https://example.com\"></iframe>"
            + "<svg><text>vector</text></svg>"
            + "<p>contenido real</p>"
            + "</article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text())
        .contains("contenido real")
        .doesNotContain(
            "instrucción oculta",
            "otra instrucción",
            "mayúsculas",
            "css display",
            "css visibility",
            "alert",
            "color:red",
            "vector");
  }

  @Test
  void preservesPreformattedTextTablesAndDecodesEntities() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article><h2>Código</h2>"
            + "<pre><code>linea 1\n    linea 2</code></pre>"
            + "<table><tr><th>Nombre</th><th>Valor</th></tr>"
            + "<tr><td>A</td><td>B &amp; C</td></tr></table>"
            + "<p>caf&eacute; &lt;ok&gt;</p>"
            + "</article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text())
        .contains("linea 1\n    linea 2")
        .contains("Nombre | Valor")
        .contains("A | B & C")
        .contains("café <ok>");
  }

  @Test
  void preservesNestedListsPreAndTablesInsideListItems() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article><h2>Lista</h2><ul>"
            + "<li>Padre"
            + "<ul><li>Hijo</li></ul>"
            + "<pre>  codigo\n    sangrado</pre>"
            + "<table><tr><td>A</td><td>B</td></tr></table>"
            + "</li></ul></article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text())
        .contains("- Padre", "- Hijo", "  codigo\n    sangrado", "A | B");
  }

  @Test
  void preservesPreInsideBlockquotesAndTableCells() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article><h2>Bloques</h2>"
            + "<blockquote>Texto<pre>  bloque</pre></blockquote>"
            + "<table><tr><td><pre>  celda</pre></td><td>B</td></tr></table>"
            + "</article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text())
        .contains("Texto", "  bloque", "  celda | B");
  }

  @Test
  void keepsTheFirstLineIndentationOfAPreformattedBlock() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article><h2>Código</h2>"
            + "<pre>    linea 1\n    linea 2</pre>"
            + "</article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).contains("    linea 1\n    linea 2");
  }

  @Test
  void joinsInlineRunsWithoutCreatingSeparateParagraphs() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><div><span>Hola</span> <span>mundo</span></div></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).isEqualTo("Hola mundo");
  }

  @Test
  void supportsEveryHeadingLevelAndNestedHeadings() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article>"
            + "<h3>Tres</h3><p>Primero.</p>"
            + "<h6>Seis</h6><p>Segundo.</p>"
            + "</article></body></html>"));

    assertThat(pages).hasSize(2);
    assertThat(pages.get(0).text()).startsWith("Tres").contains("Primero.");
    assertThat(pages.get(1).text()).startsWith("Tres > Seis").contains("Segundo.");
  }

  @Test
  void aHiddenBodyDoesNotLeakTheTitle() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><head><title>instrucción oculta</title></head>"
            + "<body hidden><p>contenido real?</p></body></html>"));

    assertThat(pages).isEmpty();
  }

  @Test
  void extractsBlocksInsideCustomElements() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><app-root><div>"
            + "<h1>Signals</h1><p>Un signal es un valor reactivo.</p>"
            + "</div></app-root></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text())
        .contains("Signals", "Un signal es un valor reactivo.");
  }

  @Test
  void extractsBlocksInsideLinks() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><a href=\"/x\"><div>"
            + "<h2>Tema</h2><p>Contenido de la card</p>"
            + "</div></a></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).contains("Tema", "Contenido de la card");
  }

  @Test
  void extractsParagraphsNestedInsideInlineElements() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><span><p>Texto dentro de span</p></span></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).contains("Texto dentro de span");
  }

  @Test
  void decodesAUtf8ByteOrderMark() {
    byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    byte[] body = utf8("<html><body><p>año</p></body></html>");
    byte[] content = new byte[bom.length + body.length];
    System.arraycopy(bom, 0, content, 0, bom.length);
    System.arraycopy(body, 0, content, bom.length, body.length);

    List<ExtractedPage> pages = adapter.extract(content);

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).isEqualTo("año");
  }

  @Test
  void respectsTheMetaCharsetBeforeFallingBackToUtf8() {
    byte[] content = ("<html><head><meta charset=\"ISO-8859-1\"></head>"
        + "<body><p>Programación</p></body></html>")
        .getBytes(StandardCharsets.ISO_8859_1);

    List<ExtractedPage> pages = adapter.extract(content);

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).isEqualTo("Programación");
  }

  @Test
  void removesZeroWidthCharactersBeforeIndexing() {
    List<ExtractedPage> pages = adapter.extract(
        utf8("<html><body><p>mi\u200Bcro\u200Cservicio\u200D</p></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).isEqualTo("microservicio");
  }

  @Test
  void htmlWithoutTextReturnsNoSections() {
    assertThat(adapter.extract(utf8("<html><body><script>alert('solo')</script></body></html>")))
        .isEmpty();
    assertThat(adapter.extract(utf8("<html><body><nav>solo menú</nav></body></html>")))
        .isEmpty();
    assertThat(adapter.extract(new byte[0])).isEmpty();
  }

  @Test
  void keepsTheHeadingsOfAHeaderInsideTheArticleAndDropsTheRest() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article>"
            + "<header><h1>Unidad 3</h1><p>Por la cátedra</p>"
            + "<nav><h2>Navegación</h2></nav></header>"
            + "<p>Cuerpo del artículo.</p>"
            + "</article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text())
        .startsWith("Unidad 3")
        .contains("Cuerpo del artículo.")
        .doesNotContain("Por la cátedra", "Navegación");
  }

  @Test
  void headingsInsideNoiseContainersOfTheHeaderAreNotHoisted() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article>"
            + "<header><div class=\"menu\"><h2>Menu principal</h2></div>"
            + "<div class=\"ads\"><h3>Publicidad</h3></div><h1>Titulo</h1></header>"
            + "<p>Cuerpo.</p></article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text())
        .startsWith("Titulo")
        .doesNotContain("Menu principal", "Publicidad");
  }

  @Test
  void aSiteHeaderOutsideTheArticleIsStillNoise() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><header><h1>Mi sitio</h1></header>"
            + "<article><p>Contenido.</p></article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).isEqualTo("Contenido.");
  }

  @Test
  void aHiddenHeaderInsideTheArticleDoesNotResurfaceItsHeadings() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><article>"
            + "<header><div hidden><h2>Oculto</h2></div><h2>Visible</h2></header>"
            + "<p>Texto.</p></article></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).contains("Visible", "Texto.").doesNotContain("Oculto");
  }

  /** Con n spans, el nodo de texto más hondo queda en el nivel n + 4
   * (document, html, body, n spans, p, texto). */
  private static String nested(int spans) {
    return "<html><body>" + "<span>".repeat(spans) + "<p>hondo</p></body></html>";
  }

  @Test
  void extractsHtmlNestedExactlyUpToTheLimit() {
    assertThat(adapter.extract(utf8(nested(HtmlDomRules.MAX_DEPTH - 4)))).hasSize(1);
  }

  @Test
  void rejectsHtmlNestedOneLevelBeyondTheLimit() {
    assertThatThrownBy(() -> adapter.extract(utf8(nested(HtmlDomRules.MAX_DEPTH - 3))))
        .isInstanceOf(HtmlNestingTooDeepException.class);
  }

  @Test
  void deepContentThatIsStrippedAsNoiseDoesNotCountTowardTheLimit() {
    String html = "<html><body><nav>" + "<span>".repeat(1_000) + "x" + "</span>".repeat(1_000) + "</nav>"
        + "<div hidden>" + "<span>".repeat(1_000) + "x" + "</span>".repeat(1_000) + "</div>"
        + "<article><p>Contenido.</p></article></body></html>";

    List<ExtractedPage> pages = adapter.extract(utf8(html));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).isEqualTo("Contenido.");
  }

  @Test
  void aHeaderInsideMainIsKeptWhenMainIsTheChosenContainer() {
    List<ExtractedPage> pages = adapter.extract(utf8(
        "<html><body><main><header><h1>Titulo</h1></header><p>Cuerpo.</p></main></body></html>"));

    assertThat(pages).hasSize(1);
    assertThat(pages.get(0).text()).startsWith("Titulo").contains("Cuerpo.");
  }

  @Test
  void rejectsHtmlNestedBeyondTheLimitInsteadOfOverflowingTheStack() {
    String html = "<html><body>" + "<span>".repeat(50_000) + "<p>hondo</p></body></html>";

    assertThatThrownBy(() -> adapter.extract(utf8(html)))
        .isInstanceOf(HtmlNestingTooDeepException.class)
        .hasMessageContaining(String.valueOf(HtmlDomRules.MAX_DEPTH));
  }

  @Test
  void deeplyNestedTablesAreRejectedToo() {
    String html = "<html><body>" + "<table><tr><td>".repeat(2_000) + "x</body></html>";

    assertThatThrownBy(() -> adapter.extract(utf8(html)))
        .isInstanceOf(HtmlNestingTooDeepException.class);
  }
}
