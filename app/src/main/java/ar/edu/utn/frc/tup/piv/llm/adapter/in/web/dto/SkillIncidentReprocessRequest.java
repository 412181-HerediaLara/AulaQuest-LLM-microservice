package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** HTTP request describing the skill and attempt to reprocess.
 * @param originSkillVersionId versión que originó el incidente
 * @param targetSkillVersionId versión segura a invocar; nula usa la de origen
 * @param targetAttemptId intento afectado a reprocesar
 * @param reason motivo acotado del reproceso */
public record SkillIncidentReprocessRequest(
    @JsonProperty("origin_skill_version_id") @NotNull UUID originSkillVersionId,
    @JsonProperty("target_skill_version_id") UUID targetSkillVersionId,
    @JsonProperty("target_attempt_id") @NotNull UUID targetAttemptId,
    @JsonProperty("reason") @NotBlank @Size(max = MAX_REASON_LENGTH) String reason) {

  /** Longitud máxima del motivo auditado. */
  static final int MAX_REASON_LENGTH = 1000;
}
