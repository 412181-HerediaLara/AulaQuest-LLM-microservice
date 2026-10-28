package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TextChunkerTest {
  private final TextChunker chunker = new TextChunker(1000, 200, 100);
  private final UUID documentId = UUID.randomUUID();
  private final UUID courseCohortId = UUID.randomUUID();

  private static final String PAGE_TEXT_OVER_MIN_SIZE =
      "Texto de una sola página, pero con la longitud suficiente (más de 100 caracteres) para "
          + "superar el tamaño mínimo de chunk exigido por TextChunker.";

  @Test
  void aShortPageBecomesASingleChunk() {
    var chunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, PAGE_TEXT_OVER_MIN_SIZE)));

    assertThat(chunks).hasSize(1);
    assertThat(chunks.get(0).pageNumber()).isEqualTo(1);
    assertThat(chunks.get(0).documentId()).isEqualTo(documentId);
    assertThat(chunks.get(0).courseCohortId()).isEqualTo(courseCohortId);
    assertThat(chunks.get(0).chunkIndex()).isZero();
  }

  @Test
  void aLongPageIsSplitWithOverlapAndKeepsPageNumbering() {
    String longText = "Oración número uno. ".repeat(120); // bien por encima de los 1000 caracteres
    var chunks =
        chunker.createChunks(courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(3, longText)));

    assertThat(chunks.size()).isGreaterThan(1);
    assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.pageNumber()).isEqualTo(3));
    // chunkIndex es global y creciente
    for (int i = 0; i < chunks.size(); i++) {
      assertThat(chunks.get(i).chunkIndex()).isEqualTo(i);
    }
  }

  @Test
  void blankPagesAreSkipped() {
    var chunks =
        chunker.createChunks(
            courseCohortId,
            documentId,
            "doc.pdf",
            List.of(new ExtractedPage(1, "   "), new ExtractedPage(2, PAGE_TEXT_OVER_MIN_SIZE)));

    assertThat(chunks).hasSize(1);
    assertThat(chunks.get(0).pageNumber()).isEqualTo(2);
  }

  @Test
  void trailingBlankPagesArePurgedWithoutRenumberingTheContentPages() {
    var chunks =
        chunker.createChunks(
            courseCohortId,
            documentId,
            "doc.pdf",
            List.of(
                new ExtractedPage(1, PAGE_TEXT_OVER_MIN_SIZE),
                new ExtractedPage(2, "\n\n\n"),
                new ExtractedPage(3, "\n")));

    assertThat(chunks).hasSize(1);
    assertThat(chunks.get(0).pageNumber()).isEqualTo(1);
  }

  @Test
  void aMidDocumentBlankPageIsDroppedKeepingOriginalPageNumbers() {
    var chunks =
        chunker.createChunks(
            courseCohortId,
            documentId,
            "doc.pdf",
            List.of(
                new ExtractedPage(1, PAGE_TEXT_OVER_MIN_SIZE),
                new ExtractedPage(2, "\n\n\n"),
                new ExtractedPage(3, PAGE_TEXT_OVER_MIN_SIZE)));

    assertThat(chunks).hasSize(2);
    assertThat(chunks).extracting(DocumentChunk::pageNumber).containsExactly(1, 3);
  }

  @Test
  void fragmentsShorterThanTheMinimumSizeAreDropped() {
    var chunks =
        chunker.createChunks(courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, "muy corto")));

    assertThat(chunks).isEmpty();
  }

  @Test
  void aDiscardedFragmentLeavesNoHoleInTheIndexSequence() {
    var chunks =
        chunker.createChunks(
            courseCohortId,
            documentId,
            "doc.pdf",
            List.of(
                new ExtractedPage(1, "Oración número uno. ".repeat(120)),
                new ExtractedPage(2, "muy corto"),
                new ExtractedPage(3, PAGE_TEXT_OVER_MIN_SIZE)));

    assertThat(chunks).isNotEmpty();
    assertThat(chunks).noneMatch(chunk -> chunk.pageNumber() == 2);
    for (int i = 0; i < chunks.size(); i++) {
      assertThat(chunks.get(i).chunkIndex()).isEqualTo(i);
    }
  }

  @Test
  void splitsAtParagraphAndQuestionBoundaries() {
    String textWithParagraphs =
        "Párrafo inicial con información relevante sobre el tema estudiado. ".repeat(15)
            + "\n\nSegundo párrafo que inicia aquí con más detalles necesarios para la prueba. "
                .repeat(15);
    var chunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, textWithParagraphs)));
    assertThat(chunks.size()).isGreaterThan(1);

    String textWithQuestions =
        "¿Cuál es la respuesta correcta a este problema planteado aquí? ".repeat(25);
    var questionChunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(2, textWithQuestions)));
    assertThat(questionChunks.size()).isGreaterThan(1);

    String textWithExclamations =
        "¡Atención a este paso fundamental en la arquitectura del sistema! ".repeat(25);
    var exclChunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(3, textWithExclamations)));
    assertThat(exclChunks.size()).isGreaterThan(1);

    String textWithLinebreaks =
        "Línea sin punto pero con salto de línea continuo para probar\n".repeat(30);
    var lbChunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(4, textWithLinebreaks)));
    assertThat(lbChunks.size()).isGreaterThan(1);
  }

  @Test
  void consecutivePiecesDoNotExceedTheChunkSizeOrOverlap() {
    // Oraciones únicas: un texto periódico produce matches de strings más largos
    // que el solapamiento real y vuelve inmedible esta aserción.
    StringBuilder builder = new StringBuilder();
    for (int i = 0; i < 60; i++) {
      builder.append("La oracion numero ").append(i).append(" aporta contenido distinto al fragmento. ");
    }
    String longText = builder.toString();
    List<DocumentChunk> chunks =
        chunker.createChunks(courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, longText)));

    assertThat(chunks.size()).isGreaterThan(1);
    for (DocumentChunk chunk : chunks) {
      assertThat(chunk.contentText().length()).isLessThanOrEqualTo(1000);
    }
    for (int i = 1; i < chunks.size(); i++) {
      int overlap = overlapBetween(chunks.get(i - 1).contentText(), chunks.get(i).contentText());
      assertThat(overlap).isLessThanOrEqualTo(200);
    }
  }

  @Test
  void overlappingPiecesKeepContinuousContext() {
    String longText =
        "Una oración con contexto que se repite hasta superar el tamaño del fragmento. ".repeat(50);
    List<DocumentChunk> chunks =
        chunker.createChunks(courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, longText)));

    assertThat(chunks.size()).isGreaterThan(1);
    for (int i = 1; i < chunks.size(); i++) {
      int overlap = overlapBetween(chunks.get(i - 1).contentText(), chunks.get(i).contentText());
      assertThat(overlap).isGreaterThan(0);
    }
  }

  @Test
  void a1600CharTextSplitsIntoExactlyTwoChunksAtASentenceBoundary() {
    // 1600 caracteres exactos: bloques de 1000 + overlap 200 -> el 2do arranca en 800.
    String text = "Oracion de relleno con contenido suficiente. ".repeat(36).substring(0, 1600);

    List<DocumentChunk> chunks =
        chunker.createChunks(courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, text)));

    assertThat(chunks).hasSize(2);
    // El corte cae en el fin de una oración, no a mitad de palabra.
    assertThat(chunks.get(0).contentText()).endsWith(".");
    // El 2do bloque abre con el solapamiento: 200 chars menos el espacio de fin de
    // oración que el trim del chunk anterior descarta.
    String expectedOverlap = chunks.get(0).contentText().substring(chunks.get(0).contentText().length() - 199);
    assertThat(chunks.get(1).contentText()).startsWith(expectedOverlap);
  }

  @Test
  void aLineWithoutLettersIsNotASectionHeading() {
    String page = "12345\n" + PAGE_TEXT_OVER_MIN_SIZE;
    List<DocumentChunk> chunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, page)));

    assertThat(chunks).isNotEmpty();
    assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.sectionTitle()).isNull());
  }

  @Test
  void aLongRunWithoutBoundariesFallsBackToTheHardCut() {
    String page = "a".repeat(2500);
    List<DocumentChunk> chunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, page)));

    assertThat(chunks).isNotEmpty();
    assertThat(chunks.get(0).contentText()).hasSize(1000);
  }

  @Test
  void aBoundaryAtTheExactCutNeverExceedsTheChunkSize() {
    // El separador ". " empieza justo en el límite de la ventana: el recorte
    // natural no puede estirar el fragmento por encima del tamaño configurado.
    String page = "a".repeat(1000) + ". " + "b".repeat(1500);
    List<DocumentChunk> chunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, page)));

    assertThat(chunks).isNotEmpty();
    assertThat(chunks).allSatisfy(
        chunk -> assertThat(chunk.contentText()).hasSizeLessThanOrEqualTo(1000));
  }

  private int overlapBetween(String previous, String current) {
    int maxOverlap = Math.min(previous.length(), current.length());
    int overlap = 0;
    for (int size = 1; size <= maxOverlap; size++) {
      if (previous.endsWith(current.substring(0, size))) {
        overlap = size;
      }
    }
    return overlap;
  }

  @Test
  void aFencedCodeBlockNeverReachesTheChunksButItsProseDoes() {
    String prose = "Resolvé el siguiente ejercicio y explicá qué devuelve el arreglo. "
        .repeat(3);
    String code = "```java\nfor (int i = 0; i < n; i++) {\n  if (a[i] > max) max = a[i];\n}\n```";
    String page = prose + "\n\n" + code;

    TextChunker.ChunkingResult result =
        chunker.createChunksDetailed(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, page)));

    assertThat(result.chunks()).hasSize(1);
    assertThat(result.chunks().get(0).contentText()).contains("Resolvé el siguiente ejercicio");
    assertThat(result.chunks().get(0).contentText())
        .doesNotContain("for (", "a[i]", "```");
    assertThat(result.discardedTableWithoutProse()).isZero();
  }

  @Test
  void aPageThatIsOnlyCodeProducesNoChunk() {
    String page = "```java\nfor (int i = 0; i < n; i++) {\n  if (a[i] > max) max = a[i];\n}\n```";

    var chunks =
        chunker.createChunks(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, page)));

    assertThat(chunks).isEmpty();
  }

  @Test
  void aTableBlockIsNotMixedWithTheParagraphThatExplainsIt() {
    String prose = "El párrafo explica que la tabla siguiente resume los valores del ensayo y cómo "
        .repeat(6);
    String table = "| indicador | valor |\n| --- | --- |\n" + "| 0 | 0 |\n".repeat(20);
    String page = prose + "\n\n" + table;

    TextChunker.ChunkingResult result =
        chunker.createChunksDetailed(
            courseCohortId, documentId, "doc.pdf", List.of(new ExtractedPage(1, page)));

    assertThat(result.chunks()).isNotEmpty();
    assertThat(result.chunks())
        .noneMatch(chunk -> chunk.contentText().contains("|") && chunk.contentText().contains("párrafo"));
    assertThat(result.discardedTableWithoutProse()).isEqualTo(1);
  }

  @Test
  void aPageWithoutItsOwnHeadingInheritsThePreviousSection() {
    String body =
        "Contenido de la segunda página con la longitud suficiente para superar el mínimo exigido "
            + "por el fragmentador y producir un fragmento válido para la prueba de herencia.";
    var chunks =
        chunker.createChunksDetailed(
            courseCohortId,
            documentId,
            "doc.pdf",
            List.of(
                new ExtractedPage(1, "Unidad 1: Introducción\n" + body),
                new ExtractedPage(2, body)));

    assertThat(chunks.chunks()).hasSize(2);
    assertThat(chunks.chunks())
        .allSatisfy(chunk -> assertThat(chunk.sectionTitle()).isEqualTo("Unidad 1: Introducción"));
  }
}
