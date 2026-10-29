package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

// DTO de frontera HTTP para GatewayUsageLog.CallRecord; componentes en
// snake_case.
public record GatewayCallRecordResponse(
    Instant at,
    ModelFunction function,
    String provider,
    String model,
    @JsonProperty("latency_ms") long latencyMs,
    GatewayUsageLog.Outcome outcome,
    @JsonProperty("input_tokens") int inputTokens,
    @JsonProperty("output_tokens") int outputTokens,
    @JsonProperty("cost_usd") @JsonSerialize(using = PlainDecimalSerializer.class) BigDecimal costUsd,
    int attempts) {

  /**
   * @param record llamada terminada registrada por el gateway.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static GatewayCallRecordResponse from(GatewayUsageLog.CallRecord record) {
    return new GatewayCallRecordResponse(
        record.at(),
        record.function(),
        record.provider(),
        record.model(),
        record.latencyMs(),
        record.outcome(),
        record.inputTokens(),
        record.outputTokens(),
        record.costUsd(),
        record.attempts());
  }

  /**
   * @param records llamadas terminadas registradas por el gateway.
   * @return los DTO de frontera equivalentes.
   */
  public static List<GatewayCallRecordResponse> from(List<GatewayUsageLog.CallRecord> records) {
    return records.stream().map(GatewayCallRecordResponse::from).toList();
  }
}
