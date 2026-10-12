package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.model.AllocationResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Resultado de asignar a varios alumnos en una sola operacion atomica.
 * @param items importes de cada alumno, en el orden recibido
 * @param coursePool bolsa del curso despues de la asignacion */
public record BulkAssignmentResponse(
    List<StudentBudgetResponse> items,
    @JsonProperty("course_pool") CoursePoolAmounts coursePool) {

  /** @param result resultado del reparto
   * @return la respuesta de cable */
  public static BulkAssignmentResponse from(AllocationResult result) {
    return new BulkAssignmentResponse(
        result.students().stream().map(StudentBudgetResponse::from).toList(),
        CoursePoolAmounts.of(result.pool()));
  }
}
