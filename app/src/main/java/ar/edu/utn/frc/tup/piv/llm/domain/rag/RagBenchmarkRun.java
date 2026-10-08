package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

// Resultado agregado de una corrida de benchmarking RAG (LLM-EP09-H08).
public record RagBenchmarkRun(
    UUID id,
    UUID courseCohortId,
    OffsetDateTime executedAt,
    int totalCases,
    int successfulCases,
    BigDecimal recallAt3,
    BigDecimal citationRate,
    BigDecimal abstentionRate,
    int crossCohortViolations,
    boolean kpiAchieved,
    List<RagCaseResult> details) {

  /** Valida la identidad de la corrida y hace inmutable el detalle. */
  public RagBenchmarkRun {
    Objects.requireNonNull(id, "id es obligatorio");
    Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
    details = List.copyOf(details);
  }
}
