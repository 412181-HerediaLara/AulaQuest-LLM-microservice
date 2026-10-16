package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TextChunkerSectionTitleTest {

  private final TextChunker chunker = new TextChunker(1000, 200, 100);
  private final UUID documentId = UUID.randomUUID();
  private final UUID courseCohortId = UUID.randomUUID();

  private static final String BODY =
      "Contenido de la unidad con la longitud suficiente para superar el tamaño mínimo exigido "
          + "por el fragmentador y producir fragmentos válidos en cada prueba.";

  @Test
  void derivesTheSectionTitleFromTheFirstHeadingLine() {
    String page = "Unidad 1: Introducción\n" + BODY;

    List<DocumentChunk> chunks =
        chunker.createChunks(courseCohortId, documentId, "m.pdf", List.of(new ExtractedPage(1, page)));

    assertThat(chunks).isNotEmpty();
    assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.sectionTitle()).isEqualTo("Unidad 1: Introducción"));
  }

  @Test
  void leavesTheSectionTitleNullWhenThereIsNoHeading() {
    List<DocumentChunk> chunks =
        chunker.createChunks(courseCohortId, documentId, "m.pdf", List.of(new ExtractedPage(1, BODY)));

    assertThat(chunks).isNotEmpty();
    assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.sectionTitle()).isNull());
  }

  @Test
  void aClosingSentenceLineIsNotAHeading() {
    String page = "Este es un párrafo de apertura que termina en punto.\n" + BODY;

    List<DocumentChunk> chunks =
        chunker.createChunks(courseCohortId, documentId, "m.pdf", List.of(new ExtractedPage(1, page)));

    assertThat(chunks).isNotEmpty();
    // La primera línea termina en punto: no es encabezado; la línea larga tampoco.
    assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.sectionTitle()).isNull());
  }

  @Test
  void theThreeArgumentLocationStillHasNoSection() {
    DocumentChunk chunk =
        DocumentChunk.of(
            new DocumentChunk.Identity(UUID.randomUUID(), courseCohortId, documentId),
            new DocumentChunk.Location("m.pdf", 1, 0),
            new DocumentChunk.Content("texto", 0.0));

    assertThat(chunk.sectionTitle()).isNull();
  }
}
