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
  void boostsChunkWithHigherLexicalCoverage() {
    DocumentChunk exact = chunk("El polimorfismo en Java permite sobrecargar métodos.", 0.80, "TEXT");
    DocumentChunk vague = chunk("Un concepto importante de la programación orientada a objetos.", 0.80, "TEXT");

    List<DocumentChunk> result = RagReranker.rerank(List.of(vague, exact), "¿Qué es el polimorfismo en Java?");

    assertThat(result).hasSize(2);
    assertThat(result.get(0).contentText()).contains("polimorfismo");
    assertThat(result.get(0).similarityScore()).isGreaterThan(result.get(1).similarityScore());
  }

  @Test
  void proseBonusAppliedOverTable() {
    DocumentChunk table = chunk("Dato 1 | Dato 2", 0.85, "TABLE");
    DocumentChunk prose = chunk("Explicación del dato en formato de prosa.", 0.85, "TEXT");

    List<DocumentChunk> result = RagReranker.rerank(List.of(table, prose), "consulta");

    assertThat(result.get(0).contentText()).contains("Explicación");
  }

  @Test
  void scoreClampedAtOne() {
    DocumentChunk high = chunk("La pila es una estructura LIFO.", 0.99, "TEXT");

    List<DocumentChunk> result = RagReranker.rerank(List.of(high), "pila estructura LIFO");

    assertThat(result.get(0).similarityScore()).isLessThanOrEqualTo(1.0);
  }
}
