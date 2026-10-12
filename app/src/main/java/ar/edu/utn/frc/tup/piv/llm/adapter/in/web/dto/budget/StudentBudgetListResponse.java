package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.model.StudentBudgetView;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** Alumnos con dinero asignado en un curso.
 * @param courseCohortId curso-cohorte
 * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
 * @param items un item por alumno con dinero asignado */
public record StudentBudgetListResponse(
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("include_non_ai") boolean includeNonAi,
    List<StudentBudgetResponse> items) {

  /** @param courseCohortId curso-cohorte
   * @param includeNonAi si se pidio contar el consumo de cursos sin IA
   * @param students alumnos con importes exactos
   * @return la respuesta de cable */
  public static StudentBudgetListResponse of(
      UUID courseCohortId, boolean includeNonAi, List<StudentBudgetView> students) {
    return new StudentBudgetListResponse(
        courseCohortId,
        includeNonAi,
        students.stream().map(StudentBudgetResponse::from).toList());
  }
}
