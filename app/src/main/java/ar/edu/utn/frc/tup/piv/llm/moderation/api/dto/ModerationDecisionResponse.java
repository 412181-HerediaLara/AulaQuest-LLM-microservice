package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Respuesta HTTP inmutable de una decisión de moderación. */
public final class ModerationDecisionResponse {
  /** Clasificación de la respuesta. */
  private final Classification classification;
  /** Resultado operativo de la respuesta. */
  private final Outcome outcome;

  /** Identidad y clasificación de la decisión.
   * @param messageId id del mensaje evaluado
   * @param decision decisión tomada
   * @param reasonCode código de motivo
   * @param classifierUsed clasificador utilizado */
  public record Classification(
      String messageId,
      ModerationDecisionEnum decision,
      String reasonCode,
      String classifierUsed) { }

  /** Métricas y degradación de la decisión.
   * @param latencyMs latencia en milisegundos
   * @param incidentId incidente asociado
   * @param degradationReason motivo de degradación */
  public record Outcome(long latencyMs, UUID incidentId, String degradationReason) { }

  /** Construye una respuesta agrupada por clasificación y resultado.
   * @param classificationParam clasificación del mensaje
   * @param outcomeParam métricas y degradación */
  public ModerationDecisionResponse(
      Classification classificationParam, Outcome outcomeParam) {
    this.classification = classificationParam;
    this.outcome = outcomeParam;
  }

  /** @return id del mensaje evaluado */
  @JsonProperty("message_id")
  public String messageId() {
    return classification.messageId();
  }

  /** @return decisión tomada */
  @JsonProperty("decision")
  public ModerationDecisionEnum decision() {
    return classification.decision();
  }

  /** @return código de motivo */
  @JsonProperty("reason_code")
  public String reasonCode() {
    return classification.reasonCode();
  }

  /** @return clasificador utilizado */
  @JsonProperty("classifier_used")
  public String classifierUsed() {
    return classification.classifierUsed();
  }

  /** @return latencia de clasificación */
  @JsonProperty("latency_ms")
  public long latencyMs() {
    return outcome.latencyMs();
  }

  /** @return incidente asociado, si existe */
  @JsonProperty("incident_id")
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public UUID incidentId() {
    return outcome.incidentId();
  }

  /** @return motivo de degradación, si aplica */
  @JsonProperty("degradation_reason")
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public String degradationReason() {
    return outcome.degradationReason();
  }
}
