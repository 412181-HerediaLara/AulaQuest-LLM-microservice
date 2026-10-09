package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.List;

/** Página del listado docente de evaluaciones.
 * @param items filas de la página
 * @param total filas que cumplen el filtro, en todas las páginas
 * @param page número de página, desde 0
 * @param size tamaño de página pedido */
public record TeacherEvaluationPage(
    List<TeacherEvaluationSummary> items, int total, int page, int size) {

  /** Copia las filas para que la página sea inmutable. */
  public TeacherEvaluationPage {
    items = List.copyOf(items);
  }
}
