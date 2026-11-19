package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import org.springframework.web.bind.annotation.BindParam;

/** @param state estado pedido, o {@code null}
 * @param minScore puntaje mínimo, o {@code null}
 * @param maxScore puntaje máximo, o {@code null}
 * @param doubt estado de la duda de la IA, o {@code null} para todos
 * @param page número de página, o {@code null} para la primera
 * @param size tamaño de página, o {@code null} para el estándar */
public record TeacherEvaluationQuery(
    String state,
    @BindParam("min_score") Integer minScore,
    @BindParam("max_score") Integer maxScore,
    String doubt,
    Integer page,
    Integer size) {

  /** Tamaño de página cuando el pedido no lo indica. */
  private static final int DEFAULT_SIZE = 20;

  /** @return la página pedida, o la primera */
  public int pageOrDefault() {
    return page == null ? 0 : page;
  }

  /** @return el tamaño pedido, o el estándar */
  public int sizeOrDefault() {
    return size == null ? DEFAULT_SIZE : size;
  }
}
