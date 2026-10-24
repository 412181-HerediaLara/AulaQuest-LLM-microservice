package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** @param decision veredicto de POST /decisions: ALLOW, BLOCK, PENDING
 * @param severity severidad LOW/MEDIUM/HIGH, o {@code null} en PENDING
 * @param category categoría pública, solo en BLOCK; solo para el docente
 * @param decisionId id de la decisión
 * @param classifierUsed proveedor que decidió, o {@code null} en PENDING
 * @param latencyMs latencia de la decisión, en milisegundos
 * @param diagnosticCode optional safe operational diagnosis */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ModerationDecisionResponse(
    @JsonProperty("decision") ModerationDecisionEnum decision,
    @JsonProperty("severity") String severity,
    @JsonProperty("category") String category,
    @JsonProperty("decision_id") UUID decisionId,
    @JsonProperty("classifier_used") String classifierUsed,
    @JsonProperty("latency_ms") long latencyMs,
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("diagnostic_code") String diagnosticCode) {

  /** Compatibility constructor.
   * @param decision verdict
   * @param severity severity
   * @param category category
   * @param decisionId decision id
   * @param classifierUsed classifier
   * @param latencyMs latency */
  public ModerationDecisionResponse(ModerationDecisionEnum decision, String severity, String category,
      UUID decisionId, String classifierUsed, long latencyMs) {
    this(decision, severity, category, decisionId, classifierUsed, latencyMs, null);
  }
}
