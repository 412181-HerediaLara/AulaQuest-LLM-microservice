package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

// Evaluación de un caso dentro de una corrida de benchmarking (LLM-EP09-H08).
public record RagCaseResult(
    UUID caseId,
    String queryText,
    boolean success,
    int rankFound,
    boolean abstained,
    boolean crossCohortViolation,
    List<UUID> retrievedChunkIds) {

  /** Valida la identidad del caso y hace inmutable la lista de fragmentos. */
  public RagCaseResult {
    Objects.requireNonNull(caseId, "caseId es obligatorio");
    retrievedChunkIds = List.copyOf(retrievedChunkIds);
  }

  /** @return cantidad de fragmentos recuperados para este caso */
  public int retrievedCount() {
    return retrievedChunkIds.size();
  }
}
