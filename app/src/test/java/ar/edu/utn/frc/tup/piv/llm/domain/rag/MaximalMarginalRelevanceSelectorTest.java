package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MaximalMarginalRelevanceSelectorTest {

  private static DocumentChunk chunk(UUID docId, int page, String text, double score) {
    return DocumentChunk.nuevo(UUID.randomUUID(), docId, "doc-" + docId + ".pdf", page, 0, text)
        .conSimilitud(score);
  }

  @Test
  void nullOrEmptyCandidatesProducesEmptyList() {
    assertThat(MaximalMarginalRelevanceSelector.select(null, 5)).isEmpty();
    assertThat(MaximalMarginalRelevanceSelector.select(List.of(), 5)).isEmpty();
    assertThat(MaximalMarginalRelevanceSelector.select(List.of(chunk(UUID.randomUUID(), 1, "t", 0.8)), 0)).isEmpty();
  }

  @Test
  void favorsAlternativeDocumentOverRedundantSameDocument() {
    UUID docA = UUID.randomUUID();
    UUID docB = UUID.randomUUID();

    DocumentChunk a1 = chunk(docA, 1, "Introducción al lenguaje Java y tipos primitivos.", 0.90);
    DocumentChunk a2 = chunk(docA, 2, "Tipos primitivos y sintaxis básica de Java.", 0.88);
    DocumentChunk b1 = chunk(docB, 1, "Estructuras de datos dinámicas: árboles y grafos.", 0.86);

    List<DocumentChunk> selected =
        MaximalMarginalRelevanceSelector.select(List.of(a1, a2, b1), 2, 0.75);

    assertThat(selected).hasSize(2);
    assertThat(selected.get(0).documentId()).isEqualTo(docA);
    assertThat(selected.get(1).documentId()).isEqualTo(docB);
  }

  @Test
  void highLambdaPrioritizesRelevancePurely() {
    UUID docA = UUID.randomUUID();
    UUID docB = UUID.randomUUID();

    DocumentChunk a1 = chunk(docA, 1, "Introducción al lenguaje Java.", 0.90);
    DocumentChunk a2 = chunk(docA, 2, "Sintaxis básica de Java.", 0.88);
    DocumentChunk b1 = chunk(docB, 1, "Estructuras de datos.", 0.86);

    List<DocumentChunk> selected =
        MaximalMarginalRelevanceSelector.select(List.of(a1, a2, b1), 2, 1.0);

    assertThat(selected).hasSize(2);
    assertThat(selected.get(0).documentId()).isEqualTo(docA);
    assertThat(selected.get(1).documentId()).isEqualTo(docA);
  }

  @Test
  void aCustomRelevanceFunctionDrivesTheSelection() {
    UUID docA = UUID.randomUUID();
    UUID docB = UUID.randomUUID();
    DocumentChunk lexical = chunk(docA, 1, "pila LIFO apilar desapilar", 0.90);
    DocumentChunk higherSimilarity = chunk(docB, 1, "contenido ajeno", 0.99);

    List<DocumentChunk> selected = MaximalMarginalRelevanceSelector.select(
        List.of(higherSimilarity, lexical), 1,
        candidate -> candidate.contentText().contains("pila") ? 1.2 : 0.5);

    assertThat(selected).containsExactly(lexical);
  }

  @Test
  void singleCandidateReturnsSingleCandidate() {
    DocumentChunk single = chunk(UUID.randomUUID(), 1, "Texto", 0.85);

    List<DocumentChunk> selected = MaximalMarginalRelevanceSelector.select(List.of(single), 3);

    assertThat(selected).containsExactly(single);
  }
}
