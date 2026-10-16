package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Estado de las respuestas guardadas de cada proveedor.
 * @param providers uno por proveedor habilitado, en el orden del ruteo */
public record ModerationPolicyResponsesResponse(
    @JsonProperty("providers") List<Item> providers) {

  /** Un proveedor; cada grupo viaja al mismo nivel.
   * @param identity quién es y cuántas respuestas hay
   * @param missing lo que falta
   * @param pace ritmo y tiempo estimado
   * @param run si hay una corrida */
  public record Item(
      @JsonUnwrapped Identity identity,
      @JsonUnwrapped Missing missing,
      @JsonUnwrapped Pace pace,
      @JsonUnwrapped Run run) {
  }

  /** @param provider id del proveedor
   * @param model modelo configurado
   * @param stored respuestas guardadas */
  public record Identity(
      @JsonProperty("provider") String provider,
      @JsonProperty("model") String model,
      @JsonProperty("stored") int stored) {
  }

  /** @param missingCalls llamadas que faltan
   * @param missingByDataset las que faltan por set
   * @param oldestResponseAt la respuesta guardada más vieja */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Missing(
      @JsonProperty("missing_calls") int missingCalls,
      @JsonProperty("missing_by_dataset") Map<String, Integer> missingByDataset,
      @JsonProperty("oldest_response_at") Instant oldestResponseAt) {
  }

  /** @param callsPerMinute ritmo configurado
   * @param estimatedMinutes tiempo estimado */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Pace(
      @JsonProperty("calls_per_minute") Double callsPerMinute,
      @JsonProperty("estimated_minutes") Double estimatedMinutes) {
  }

  /** @param running si alguna instancia está completando
   * @param stoppedReason RATE_LIMITED, PROVIDER_DOWN, BUDGET_EXHAUSTED o
   *     BREAKER_OPEN */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Run(
      @JsonProperty("running") boolean running,
      @JsonProperty("stopped_reason") String stoppedReason) {
  }
}
