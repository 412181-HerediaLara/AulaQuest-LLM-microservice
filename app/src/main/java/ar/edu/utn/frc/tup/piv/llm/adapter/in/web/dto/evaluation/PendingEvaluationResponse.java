package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PendingEvaluation;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

// Evaluación pendiente de un curso expuesta en el contrato HTTP, en snake_case.
public record PendingEvaluationResponse(
    UUID id,
    @JsonProperty("attempt_id") UUID attemptId,
    @JsonProperty("assignment_id") UUID assignmentId,
    @JsonProperty("calibration_run_id") UUID calibrationRunId,
    String state,
    String reason,
    @JsonProperty("queued_at") OffsetDateTime queuedAt) {

  /** @param pending evaluación pendiente de dominio
   * @return el DTO de frontera equivalente */
  public static PendingEvaluationResponse from(PendingEvaluation pending) {
    return new PendingEvaluationResponse(
        pending.id(),
        pending.attemptId(),
        pending.assignmentId(),
        pending.calibrationRunId(),
        pending.state(),
        pending.reason(),
        pending.queuedAt());
  }
}
