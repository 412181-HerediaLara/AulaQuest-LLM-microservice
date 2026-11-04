package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** @param materialId identidad del material en Cursos
 * @param version versión que falló
 * @param courseCohortId cohorte propietaria
 * @param failureReason código contractual del fallo
 * @param subReason sub-código granular opcional
 * @param humanHint pista opcional para el docente */
public record MaterialIndexingFailedPayload(
    @JsonProperty("material_id") String materialId,
    int version,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("failure_reason") MaterialIndexingFailureReason failureReason,
    @JsonProperty("sub_reason") String subReason,
    @JsonProperty("human_hint") String humanHint) {

  /** Constructor retrocompatible de 4 argumentos.
   * @param materialIdParam identidad del material
   * @param versionParam versión que falló
   * @param courseCohortIdParam cohorte propietaria
   * @param failureReasonParam motivo de falla */
  public MaterialIndexingFailedPayload(
      String materialIdParam,
      int versionParam,
      UUID courseCohortIdParam,
      MaterialIndexingFailureReason failureReasonParam) {
    this(materialIdParam, versionParam, courseCohortIdParam, failureReasonParam, null, null);
  }
}
