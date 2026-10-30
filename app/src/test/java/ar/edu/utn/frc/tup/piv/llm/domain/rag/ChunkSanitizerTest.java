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
  void aTableOfNumbersWithEnoughContentIsKept() {
    StringBuilder table = new StringBuilder("| nota | alumno |\n| --- | --- |\n");
    for (int i = 0; i < 40; i++) {
      table.append("| 2024 | 1500 |\n");
    }
    DocumentChunk chunk = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "notas.pdf", 1, 0, table.toString())
        .conClasificacion("TABLE", null);

    var result = sanitizer.sanitizeDetailed(List.of(chunk), 20);

    assertThat(result.chunks()).hasSize(1);
    assertThat(result.discardedTableWithoutProse()).isZero();
  }

  @Test
  void aFigureCaptionIsKeptBecauseItIsItsOnlyCiteableText() {
    DocumentChunk figure = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "figura.png", 1, 0, "imagen corta")
        .conClasificacion("FIGURE", "figure/1/img.png");

    var result = sanitizer.sanitizeDetailed(List.of(figure), 10);

    assertThat(result.chunks()).hasSize(1);
    assertThat(result.chunks().get(0).pageType()).isEqualTo("FIGURE");
  }

  @Test
  void aCoverPageIsDiscardedDuringSanitization() {
    String cover = """
        Universidad Tecnológica Nacional
        Facultad Regional Córdoba
        Cátedra de Paradigmas de Programación
        Año 2024
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "apunte.pdf", 1, 0, cover);

    var result = sanitizer.sanitizeDetailed(List.of(chunk), 10);

    assertThat(result.chunks()).isEmpty();
  }

  @Test
  void aTableOfContentsIsDiscardedDuringSanitization() {
    String toc = """
        Índice General
        1. Introducción a la algorítmica ................. 3
        2. Tipos de datos primitivos ...................... 7
        """;
    DocumentChunk chunk = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "apunte.pdf", 2, 0, toc);

    var result = sanitizer.sanitizeDetailed(List.of(chunk), 10);

    assertThat(result.chunks()).isEmpty();
  }

  @Test
  void nullContentChunkIsDiscardedSafely() {
    DocumentChunk nullChunk = DocumentChunk.nuevo(
        UUID.randomUUID(), UUID.randomUUID(), "doc.pdf", 1, 0, null);
    var result = sanitizer.sanitizeDetailed(List.of(nullChunk), 10);
    assertThat(result.chunks()).isEmpty();
  }
}
