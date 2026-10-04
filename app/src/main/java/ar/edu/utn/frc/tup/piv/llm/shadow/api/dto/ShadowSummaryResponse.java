package ar.edu.utn.frc.tup.piv.llm.shadow.api.dto;

import ar.edu.utn.frc.tup.piv.llm.shadow.domain.ShadowMetrics;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Resumen de comparación candidata vs. baseline expuesto en el contrato HTTP. */
public record ShadowSummaryResponse(
    @JsonProperty("total_cases") int totalCases,
    @JsonProperty("compared_cases") int comparedCases,
    @JsonProperty("failed_cases") int failedCases,
    double mae,
    double bias,
    @JsonProperty("max_divergence") double maxDivergence,
    @JsonProperty("share_over_threshold") double shareOverThreshold,
    @JsonProperty("baseline_mae_vs_human") Double baselineMaeVsHuman,
    @JsonProperty("candidate_mae_vs_human") Double candidateMaeVsHuman,
    @JsonProperty("most_divergent") List<ShadowCaseDeltaResponse> mostDivergent,
    ShadowMetrics.Recommendation recommendation) {

  /** @param summary resumen de dominio a exponer
   * @return el DTO de frontera con nombres de cable snake_case, o {@code null} si no hay resumen */
  public static ShadowSummaryResponse from(ShadowMetrics.Summary summary) {
    if (summary == null) {
      return null;
    }
    return new ShadowSummaryResponse(
        summary.totalCases(),
        summary.comparedCases(),
        summary.failedCases(),
        summary.mae(),
        summary.bias(),
        summary.maxDivergence(),
        summary.shareOverThreshold(),
        summary.baselineMaeVsHuman(),
        summary.candidateMaeVsHuman(),
        summary.mostDivergent().stream().map(ShadowCaseDeltaResponse::from).toList(),
        summary.recommendation());
  }
}
