package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import java.util.List;

/** Página del listado docente de evaluaciones en el cable HTTP.
 * @param items filas de la página
 * @param total filas que cumplen el filtro, en todas las páginas
 * @param page número de página, desde 0
 * @param size tamaño de página pedido */
public record TeacherEvaluationPageResponse(
    List<TeacherEvaluationSummaryResponse> items, int total, int page, int size) {

  /** @param evaluationPage página del listado
   * @return el DTO de frontera equivalente */
  public static TeacherEvaluationPageResponse from(TeacherEvaluationPage evaluationPage) {
    return new TeacherEvaluationPageResponse(
        evaluationPage.items().stream().map(TeacherEvaluationSummaryResponse::from).toList(),
        evaluationPage.total(),
        evaluationPage.page(),
        evaluationPage.size());
  }
}
