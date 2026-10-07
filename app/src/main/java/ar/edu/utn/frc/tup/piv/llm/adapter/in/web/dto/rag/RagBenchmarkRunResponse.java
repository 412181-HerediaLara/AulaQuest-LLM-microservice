package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// Corrida de benchmark RAG expuesta en snake_case, con KPIs y detalle. Usa
// `//` y no Javadoc: Checkstyle exige @param por componente y PMD CommentSize
// topa el Javadoc en 6 líneas para records con muchos componentes.
public record RagBenchmarkRunResponse(
    @JsonProperty("run_id") UUID runId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("executed_at") OffsetDateTime executedAt,
    @JsonProperty("total_cases") int totalCases,
    @JsonProperty("successful_cases") int successfulCases,
    @JsonProperty("recall_at_3") BigDecimal recallAt3,
    @JsonProperty("citation_rate") BigDecimal citationRate,
    @JsonProperty("abstention_rate") BigDecimal abstentionRate,
    @JsonProperty("cross_cohort_violations") int crossCohortViolations,
    @JsonProperty("kpi_achieved") boolean kpiAchieved,
    @JsonProperty("summary") String summary,
    @JsonProperty("details") List<RagCaseResultResponse> details) {

  /** Resumen cuando la corrida cumple los KPIs. */
  private static final String SUMMARY_OK =
      "Cumple los estándares de calidad de cátedra (Recall@3 >= 85% y 0 cruces).";

  /** @param run corrida de dominio
   * @return el DTO de frontera equivalente con su resumen */
  public static RagBenchmarkRunResponse from(RagBenchmarkRun run) {
    return new RagBenchmarkRunResponse(
        run.id(),
        run.courseCohortId(),
        run.executedAt(),
        run.totalCases(),
        run.successfulCases(),
        run.recallAt3(),
        run.citationRate(),
        run.abstentionRate(),
        run.crossCohortViolations(),
        run.kpiAchieved(),
        summary(run),
        run.details().stream().map(RagCaseResultResponse::from).toList());
  }

  private static String summary(RagBenchmarkRun run) {
    if (run.kpiAchieved()) {
      return SUMMARY_OK;
    }
    return "No cumple los estándares de calidad de cátedra (Recall@3 = "
        + run.recallAt3().toPlainString()
        + "; cruces de cohorte = "
        + run.crossCohortViolations()
        + "; se requieren Recall@3 >= 85% y 0 cruces).";
  }
}
