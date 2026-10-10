package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import java.math.BigDecimal;

// DTO de frontera HTTP para GatewayUsageLog.Summary; componentes en snake_case.
public record GatewayUsageSummaryResponse(
    ModelFunction function,
    long calls,
    long errors,
    @JsonProperty("input_tokens") int inputTokens,
    @JsonProperty("output_tokens") int outputTokens,
    @JsonProperty("cost_usd") @JsonSerialize(using = PlainDecimalSerializer.class) BigDecimal costUsd,
    @JsonProperty("avg_latency_ms") double avgLatencyMs) {

  /**
   * @param summary métricas agregadas de una función de IA.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static GatewayUsageSummaryResponse from(GatewayUsageLog.Summary summary) {
    return new GatewayUsageSummaryResponse(
        summary.function(),
        summary.calls(),
        summary.errors(),
        summary.inputTokens(),
        summary.outputTokens(),
        summary.costUsd(),
        summary.avgLatencyMs());
  }
}
