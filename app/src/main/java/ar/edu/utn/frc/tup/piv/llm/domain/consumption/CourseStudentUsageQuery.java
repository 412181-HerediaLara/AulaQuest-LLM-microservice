package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Objects;
import java.util.UUID;

/** Uso del tutor por alumno de una cohorte ya autorizada, paginado.
 * @param courseCohortId cohorte autorizada
 * @param filter período UTC y filtro de modo IA
 * @param page número de página, desde cero
 * @param size filas por página, hasta {@link UserQuery#MAX_SIZE} */
public record CourseStudentUsageQuery(UUID courseCohortId, ConsumptionFilter filter, int page, int size) {

  /** Valida cohorte, página y tamaño. */
  public CourseStudentUsageQuery {
    Objects.requireNonNull(courseCohortId, "courseCohortId");
    Objects.requireNonNull(filter, "filter");
    if (page < 0) {
      throw new InvalidConsumptionParameterException("page", "page no puede ser negativa");
    }
    if (size < 1 || size > UserQuery.MAX_SIZE) {
      throw new InvalidConsumptionParameterException("size", "size debe estar entre 1 y " + UserQuery.MAX_SIZE);
    }
  }

  /** @param courseCohortId cohorte autorizada
   * @param filter período y modo
   * @param pageText página, o nulo para la primera
   * @param sizeText filas por página, o nulo para el valor por defecto
   * @return la consulta validada */
  public static CourseStudentUsageQuery parse(UUID courseCohortId, ConsumptionFilter filter,
      String pageText, String sizeText) {
    return new CourseStudentUsageQuery(courseCohortId, filter, number("page", pageText, 0),
        number("size", sizeText, UserQuery.DEFAULT_SIZE));
  }

  /** @return filas que se saltean antes de esta página */
  public long offset() {
    return (long) page * size;
  }

  private static int number(String name, String text, int fallback) {
    if (text == null || text.isBlank()) {
      return fallback;
    }
    try {
      return Integer.parseInt(text.trim());
    } catch (NumberFormatException failure) {
      throw new InvalidConsumptionParameterException(name, name + " debe ser un numero entero", failure);
    }
  }
}
