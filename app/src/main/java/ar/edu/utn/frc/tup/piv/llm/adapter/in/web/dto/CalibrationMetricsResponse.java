package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record CalibrationMetricsResponse(
    @JsonProperty("run_id") UUID runId,
    List<MetricItem> metrics) {
  /** Copies metrics defensively. */
  public CalibrationMetricsResponse {
    metrics = List.copyOf(metrics);
  }

  public record MetricItem(
      @JsonProperty("run_id") UUID runId,
      @JsonProperty("case_id") UUID caseId,
      @JsonProperty("subcriterion_id") UUID subcriterionId,
      @JsonProperty("human_score") BigDecimal humanScore,
      @JsonProperty("model_score") BigDecimal modelScore,
      @JsonProperty("absolute_error") BigDecimal absoluteError,
      BigDecimal threshold,
      String dimension,
      @JsonInclude(JsonInclude.Include.NON_NULL) Boolean unstable) {
  }
}
