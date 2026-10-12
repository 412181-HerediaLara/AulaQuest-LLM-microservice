package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.model.AllocationResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/** Resultado de asignar a un alumno: lo suyo y la bolsa resultante.
 * @param student importes del alumno, al nivel del objeto
 * @param coursePool bolsa del curso despues de la asignacion */
public record AssignmentResponse(
    @JsonUnwrapped StudentBudgetResponse student,
    @JsonProperty("course_pool") CoursePoolAmounts coursePool) {

  /** @param result resultado de un reparto a un solo alumno
   * @return la respuesta de cable */
  public static AssignmentResponse from(AllocationResult result) {
    return new AssignmentResponse(
        StudentBudgetResponse.from(result.students().get(0)),
        CoursePoolAmounts.of(result.pool()));
  }
}
