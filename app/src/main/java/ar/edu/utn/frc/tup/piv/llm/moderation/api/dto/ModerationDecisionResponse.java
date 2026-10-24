package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.UUID;

/** @param decision ALLOW, BLOCK o PENDING
 * @param severity LOW/MEDIUM/HIGH; null en PENDING
 * @param category categoría pública del BLOCK, reservada al docente
 * @param decisionId id de la decisión
 * @param classifierUsed proveedor; null en PENDING
 * @param observation latencia y diagnóstico opcional, planos en JSON */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ModerationDecisionResponse(
    @JsonProperty("decision") ModerationDecisionEnum decision,
    @JsonProperty("severity") String severity,
    @JsonProperty("category") String category,
    @JsonProperty("decision_id") UUID decisionId,
    @JsonProperty("classifier_used") String classifierUsed,
    @JsonUnwrapped Observation observation) {

  /** @param latencyMs latencia en milisegundos
   * @param diagnosticCode diagnóstico opcional seguro */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Observation(
      @JsonProperty("latency_ms") long latencyMs,
      @JsonInclude(JsonInclude.Include.NON_NULL)
      @JsonProperty("diagnostic_code") String diagnosticCode) { }

  /** @param decisionParam veredicto
   * @param severityParam severidad
   * @param categoryParam categoría
   * @param decisionIdParam id público
   * @param classifierUsedParam proveedor
   * @param latencyMs latencia */
  public ModerationDecisionResponse(ModerationDecisionEnum decisionParam, String severityParam, String categoryParam,
      UUID decisionIdParam, String classifierUsedParam, long latencyMs) {
    this(decisionParam, severityParam, categoryParam, decisionIdParam, classifierUsedParam,
        new Observation(latencyMs, null));
  }

  /** @param code diagnóstico opcional
   * @return la misma respuesta con información operativa aditiva */
  public ModerationDecisionResponse withDiagnostic(String code) {
    return new ModerationDecisionResponse(decision, severity, category, decisionId, classifierUsed,
        new Observation(latencyMs(), code));
  }

  /** @return latencia existente, sin cambiar su nombre público */
  public long latencyMs() {
    return observation.latencyMs();
  }

  /** @return diagnóstico opcional */
  public String diagnosticCode() {
    return observation.diagnosticCode();
  }
}
