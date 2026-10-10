package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.PendingEvaluationCount;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/** Conteo de intentos sin nota de un curso en el cable HTTP, en snake_case.
 * @param courseCohortId cohorte del curso consultado
 * @param pendingCount cantidad de intentos sin nota
 * @param oldestPendingAt fecha del más antiguo; se omite si no hay pendientes */
public record PendingEvaluationCountResponse(
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("pending_count") long pendingCount,
    @JsonProperty("oldest_pending_at") @JsonInclude(JsonInclude.Include.NON_NULL)
        Instant oldestPendingAt) {
  /** @param count conteo del curso
   * @return el DTO de frontera equivalente */
  public static PendingEvaluationCountResponse from(PendingEvaluationCount count) {
    return new PendingEvaluationCountResponse(
        count.courseCohortId(), count.pendingCount(), count.oldestPendingAt());
  }
}
