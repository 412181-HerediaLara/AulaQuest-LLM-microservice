package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.UUID;

/** Una activación o vuelta atrás; el cambio y su origen viajan al mismo nivel.
 * @param id orden de registro; la activa es la mayor
 * @param change qué versión pasó a regir y cómo
 * @param provenance quién lo pidió y por qué
 * @param createdAt cuándo se registró */
public record ModerationPolicyActivationResponse(
    @JsonProperty("id") long id,
    @JsonUnwrapped Change change,
    @JsonUnwrapped Provenance provenance,
    @JsonProperty("created_at") Instant createdAt) {

  /** @param policyVersion versión que pasó a regir
   * @param previousVersion la que regía, nula en la primera activación
   * @param action ACTIVATE o ROLLBACK */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Change(
      @JsonProperty("policy_version") int policyVersion,
      @JsonProperty("previous_version") Integer previousVersion,
      @JsonProperty("action") String action) {
  }

  /** @param actor ADMIN que la pidió
   * @param reason motivo
   * @param exceptionReason motivo de la excepción, nulo si no hubo */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Provenance(
      @JsonProperty("actor") UUID actor,
      @JsonProperty("reason") String reason,
      @JsonProperty("exception_reason") String exceptionReason) {
  }
}
