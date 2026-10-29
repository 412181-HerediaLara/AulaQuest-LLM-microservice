package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChunkSanitizerTest {
  private final ChunkSanitizer sanitizer = new ChunkSanitizer();

  @Test
  void testSanitizeNull() {
    assertThat(sanitizer.sanitize(null, 10)).isEmpty();
  }

  @Test
  void testSanitizeEmptyOrBlankChunks() {
    UUID c = UUID.randomUUID();
    UUID d = UUID.randomUUID();
    List<DocumentChunk> chunks = List.of(
        DocumentChunk.nuevo(c, d, "d", 1, 0, ""),
        DocumentChunk.nuevo(c, d, "d", 1, 1, "   "),
        DocumentChunk.nuevo(c, d, "d", 1, 2, "valido")
    );
    assertThat(sanitizer.sanitize(chunks, 3)).hasSize(1);
    assertThat(sanitizer.sanitize(chunks, 3).get(0).contentText()).isEqualTo("valido");
  }

  @Test
  void testSanitizeMinSize() {
    UUID c = UUID.randomUUID();
    UUID d = UUID.randomUUID();
    List<DocumentChunk> chunks = List.of(
        DocumentChunk.nuevo(c, d, "d", 1, 0, "muy corto"),
        DocumentChunk.nuevo(c, d, "d", 1, 1, "este si tiene el largo necesario para pasar")
    );
    assertThat(sanitizer.sanitize(chunks, 20)).hasSize(1);
  }

  @Test
  void aTableWithoutEnoughProseIsDiscardedAndCounted() {
    StringBuilder table = new StringBuilder("| indicador | valor |\n| --- | --- |\n");
    for (int i = 0; i < 30; i++) {
      table.append("| 0 | 0 |\n");
    }
    UUID c = UUID.randomUUID();
    UUID d = UUID.randomUUID();
    List<DocumentChunk> chunks =
        List.of(DocumentChunk.nuevo(c, d, "d", 1, 0, table.toString()));

    var result = sanitizer.sanitizeDetailed(chunks, 20);

    assertThat(result.chunks()).isEmpty();
    assertThat(result.discardedTableWithoutProse()).isEqualTo(1);
  }

  @Test
  void aChunkThatStillCarriesCodeKeepsOnlyItsProse() {
    String prose = "La explicación previa al ejemplo describe el algoritmo completo. ";
    String content = prose + "\n\n```java\nfor (int i = 0; i < n; i++) {\n}\n```";
    DocumentChunk chunk = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "d", 1, 0, content);

    var result = sanitizer.sanitizeDetailed(List.of(chunk), 20);

    assertThat(result.chunks()).hasSize(1);
    assertThat(result.chunks().get(0).contentText()).isEqualTo(prose.strip());
    assertThat(result.chunks().get(0).contentText()).doesNotContain("for (", "```");
  }

  @Test
  void aTableWithEnoughExplanatoryProseIsKept() {
    String prose = "La tabla siguiente explica cómo se calcula cada indicador del ensayo. ".repeat(4);
    String content = prose + "\n\n| indicador | valor |\n| --- | --- |\n| 1 | 2 |";
    UUID c = UUID.randomUUID();
    UUID d = UUID.randomUUID();
    List<DocumentChunk> chunks =
        List.of(DocumentChunk.nuevo(c, d, "d", 1, 0, content));

    var result = sanitizer.sanitizeDetailed(chunks, 20);

    assertThat(result.chunks()).hasSize(1);
    assertThat(result.discardedTableWithoutProse()).isZero();
  }

  @Test
  void aFigureWithoutEnoughTextIsDiscarded() {
    DocumentChunk figure = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "figura.png", 1, 0, "imagen corta")
        .conClasificacion("FIGURE", "figure/1/img.png");

    var result = sanitizer.sanitizeDetailed(List.of(figure), 10);

    assertThat(result.chunks()).isEmpty();
  }

  @Test
  void aFigureWithSufficientTextIsKept() {
    String longText = "Esta figura ilustra la topología completa de la red y los puertos asignados a cada nodo de cómputo.";
    DocumentChunk figure = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "figura.png", 1, 0, longText)
        .conClasificacion("FIGURE", "figure/1/img.png");

    var result = sanitizer.sanitizeDetailed(List.of(figure), 10);

    assertThat(result.chunks()).hasSize(1);
    assertThat(result.chunks().get(0).contentText()).isEqualTo(longText);
  }

  @Test
  void aFigureWithCoordinatesButNoProseIsDiscardedAndCounted() {
    String coordinates = "1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0, 11.0, 12.0, "
        + "13.0, 14.0, 15.0, 16.0, 17.0, 18.0, 19.0, 20.0, 21.0, 22.0, 23.0, 24.0";
    DocumentChunk figure = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "figura.png", 1, 0, coordinates)
        .conClasificacion("FIGURE", "figure/1/img.png");

    var result = sanitizer.sanitizeDetailed(List.of(figure), 10);

    assertThat(result.chunks()).isEmpty();
    assertThat(result.discardedFigureWithoutText()).isEqualTo(1);
  }

  @Test
  void theFigureRuleOnlyAppliesToFigurePages() {
    DocumentChunk text = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "apunte.pdf", 1, 0, "imagen corta")
        .conClasificacion("TEXT", null);

    var result = sanitizer.sanitizeDetailed(List.of(text), 10);

    assertThat(result.chunks()).hasSize(1);
    assertThat(result.discardedFigureWithoutText()).isZero();
  }
}
