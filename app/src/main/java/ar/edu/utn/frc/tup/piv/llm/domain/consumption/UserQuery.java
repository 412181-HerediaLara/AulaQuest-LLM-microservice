package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.UUID;

/** Consulta de consumo por usuario: rol, curso opcional y pagina.
 * @param role rol por el que se filtra
 * @param courseCohortId curso al que se acota, o {@code null} para todos
 * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
 * @param page numero de pagina, desde cero
 * @param size filas por pagina, hasta {@link #MAX_SIZE} */
public record UserQuery(
    ConsumptionRole role, UUID courseCohortId, boolean includeNonAi, int page, int size) {

  /** Filas por pagina si no se pide otro tamano. */
  public static final int DEFAULT_SIZE = 20;
  /** Tope de filas por pagina. */
  public static final int MAX_SIZE = 100;

  /** Valida la pagina y el tamano. */
  public UserQuery {
    if (page < 0) {
      throw new InvalidConsumptionParameterException("page", "page no puede ser negativa");
    }
    if (size < 1 || size > MAX_SIZE) {
      throw new InvalidConsumptionParameterException(
          "size", "size debe estar entre 1 y " + MAX_SIZE);
    }
  }

  /** @param roleText {@code PROFESSOR} o {@code STUDENT}
   * @param courseText UUID del curso, o nulo
   * @param includeNonAiText {@code true} o {@code false}, o nulo
   * @param pageText numero de pagina, o nulo para la primera
   * @param sizeText filas por pagina, o nulo para el valor por defecto
   * @return la consulta validada */
  public static UserQuery parse(
      String roleText,
      String courseText,
      String includeNonAiText,
      String pageText,
      String sizeText) {
    return new UserQuery(
        ConsumptionRole.parse(roleText),
        course(courseText),
        ConsumptionFilter.parseIncludeNonAi(includeNonAiText),
        number("page", pageText, 0),
        number("size", sizeText, DEFAULT_SIZE));
  }

  /** @return filas que se saltean antes de esta pagina */
  public long offset() {
    return (long) page * size;
  }

  private static UUID course(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(text.trim());
    } catch (IllegalArgumentException exception) {
      throw new InvalidConsumptionParameterException(
          "course_cohort_id", "course_cohort_id debe ser un UUID", exception);
    }
  }

  private static int number(String name, String text, int fallback) {
    if (text == null || text.isBlank()) {
      return fallback;
    }
    try {
      return Integer.parseInt(text.trim());
    } catch (NumberFormatException exception) {
      throw new InvalidConsumptionParameterException(
          name, name + " debe ser un numero entero", exception);
    }
  }
}
