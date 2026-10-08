package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Objects;
import java.util.UUID;

// Caso de prueba etiquetado de la suite de benchmarking RAG (LLM-EP09-H08,
// Taiga #3999): consulta y expectativa contra el material indexado.
public record RagBenchmarkCase(
    UUID id,
    UUID courseCohortId,
    String queryText,
    UUID expectedDocumentId,
    String expectedDocumentName,
    Integer expectedPageNumber,
    boolean expectAbstention,
    boolean active) {

  /** Valida las invariantes del caso: identidad y consulta obligatorias, y
   * expectativa coherente (fuente esperada o abstención explícita). */
  public RagBenchmarkCase {
    Objects.requireNonNull(id, "id es obligatorio");
    Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
    if (queryText == null || queryText.isBlank()) {
      throw new IllegalArgumentException("queryText es obligatorio");
    }
    boolean named = expectedDocumentName != null && !expectedDocumentName.isBlank();
    if (!expectAbstention && expectedDocumentId == null && !named) {
      throw new IllegalArgumentException(
          "Debe especificarse documento esperado o expectAbstention = true");
    }
  }
}
