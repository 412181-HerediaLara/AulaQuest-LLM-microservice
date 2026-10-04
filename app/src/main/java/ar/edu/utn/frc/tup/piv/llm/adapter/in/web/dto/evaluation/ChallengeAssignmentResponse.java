package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ChallengeAssignment;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

// Asignación de calibración de un desafío en el contrato HTTP, en snake_case.
public record ChallengeAssignmentResponse(
    @JsonProperty("challenge_id") UUID challengeId,
    @JsonProperty("calibration_run_id") UUID calibrationRunId,
    @JsonProperty("locked_at") OffsetDateTime lockedAt) {

  /** @param assignment asignación de dominio
   * @return el DTO de frontera equivalente */
  public static ChallengeAssignmentResponse from(ChallengeAssignment assignment) {
    return new ChallengeAssignmentResponse(
        assignment.challengeId(), assignment.calibrationRunId(), assignment.lockedAt());
  }
}
