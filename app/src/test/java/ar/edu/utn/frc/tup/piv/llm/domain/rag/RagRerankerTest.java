package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RagRerankerTest {

  private static DocumentChunk chunk(String text, double score, String pageType) {
    return DocumentChunk.nuevo(UUID.randomUUID(), UUID.randomUUID(), "manual.pdf", 1, 0, text)
        .conSimilitud(score)
        .conClasificacion(pageType, null);
  }

  @Test
  void nullOrEmptyCandidatesProducesEmptyList() {
    assertThat(RagReranker.rerank(null, "consulta")).isEmpty();
    assertThat(RagReranker.rerank(List.of(), "consulta")).isEmpty();
  }

  @Test
  void nullOrBlankQueryPreservesSimilarityOrder() {
    DocumentChunk c1 = chunk("primer contenido", 0.70, "TEXT");
    DocumentChunk c2 = chunk("segundo contenido", 0.90, "TEXT");

    List<DocumentChunk> result = RagReranker.rerank(List.of(c1, c2), null);

    assertThat(result).extracting(DocumentChunk::similarityScore).containsExactly(0.90, 0.70);
  }

  @Test
  void boostsChunkWithHigherLexicalCoverageWithoutRewritingSimilarity() {
    DocumentChunk exact = chunk("El polimorfismo en Java permite sobrecargar métodos.", 0.80, "TEXT");
    DocumentChunk vague = chunk("Un concepto importante de la programación orientada a objetos.", 0.80, "TEXT");

    List<DocumentChunk> result = RagReranker.rerank(List.of(vague, exact), "¿Qué es el polimorfismo en Java?");

    assertThat(result).hasSize(2);
    assertThat(result.get(0).contentText()).contains("polimorfismo");
    assertThat(result).extracting(DocumentChunk::similarityScore).containsExactly(0.80, 0.80);
  }

  @Test
  void proseBonusAppliedOverTable() {
    DocumentChunk table = chunk("Dato 1 | Dato 2", 0.85, "TABLE");
    DocumentChunk prose = chunk("Explicación del dato en formato de prosa.", 0.85, "TEXT");

    List<DocumentChunk> result = RagReranker.rerank(List.of(table, prose), "consulta");

    assertThat(result.get(0).contentText()).contains("Explicación");
    assertThat(result).extracting(DocumentChunk::similarityScore).containsExactly(0.85, 0.85);
  }

  @Test
  void theLexicalBoostStillAppliesWhenBothCandidatesAreHighSimilarity() {
    DocumentChunk matching = chunk("pila LIFO apilar desapilar", 0.90, "TEXT");
    DocumentChunk noMatch = chunk("contenido ajeno a la pregunta", 0.99, "TEXT");

    List<DocumentChunk> result =
        RagReranker.rerank(List.of(noMatch, matching), "pila LIFO apilar desapilar");

    assertThat(result.get(0).contentText()).contains("pila");
  }

  @Test
  void aBoostedCandidateKeepsItsRawScoreSoTheSupportGateDoesNotMove() {
    DocumentChunk boosted = chunk("La pila es una estructura LIFO.", 0.72, "TEXT");

    List<DocumentChunk> result = RagReranker.rerank(List.of(boosted), "pila estructura LIFO");

    assertThat(result.get(0).similarityScore()).isEqualTo(0.72);
  }

  @Test
  void relevanceScoreIsTheOneUsedForRankingAndCanExceedOne() {
    DocumentChunk chunk = chunk("pila LIFO apilar", 0.99, "TEXT");

    assertThat(RagReranker.relevanceScore(chunk, "pila LIFO apilar")).isGreaterThan(1.0);
  }

  @Test
  void relevanceScoreWithoutQueryAppliesProseBonusOnlyToProseChunks() {
    DocumentChunk prose = chunk("texto explicativo", 0.80, "TEXT");
    DocumentChunk table = chunk("dato 1 | dato 2", 0.80, "TABLE");

    assertThat(RagReranker.relevanceScore(prose, null))
        .isEqualTo(0.80 + SupportPolicy.TIE_TOLERANCE);
    assertThat(RagReranker.relevanceScore(prose, "   "))
        .isEqualTo(0.80 + SupportPolicy.TIE_TOLERANCE);
    assertThat(RagReranker.relevanceScore(table, null)).isEqualTo(0.80);
  }

  @Test
  void rerankHandlesNullOrBlankChunkContentWithoutError() {
    DocumentChunk emptyContent = chunk("", 0.85, "TEXT");
    DocumentChunk blankContent = chunk("   ", 0.85, "TEXT");
    DocumentChunk normal = chunk("pila y colas", 0.85, "TEXT");

    List<DocumentChunk> result =
        RagReranker.rerank(List.of(emptyContent, blankContent, normal), "pila");

    assertThat(result).hasSize(3);
    assertThat(result.get(0).contentText()).isEqualTo("pila y colas");
  }

  @Test
  void equalRankingScoresFallBackToADeterministicOrder() {
    UUID documentId = UUID.randomUUID();
    DocumentChunk first = DocumentChunk.nuevo(documentId, documentId, "doc.pdf", 1, 0, "texto")
        .conSimilitud(0.80);
    DocumentChunk second = DocumentChunk.nuevo(documentId, documentId, "doc.pdf", 2, 0, "texto")
        .conSimilitud(0.80);

    List<DocumentChunk> result = RagReranker.rerank(List.of(second, first), "texto");

    assertThat(result).extracting(DocumentChunk::pageNumber).containsExactly(1, 2);
  }
}
