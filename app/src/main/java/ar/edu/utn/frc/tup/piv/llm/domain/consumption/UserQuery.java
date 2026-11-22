package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.UUID;

/** Filtros, orden y página de un informe de consumo.
 * @param role rol consultado
 * @param courseCohortId cohorte opcional
 * @param includeNonAi si incluye consumo sin IA
 * @param window número y tamaño de página
 * @param options filtros y orden del informe */
public record UserQuery(
    ConsumptionRole role, UUID courseCohortId, boolean includeNonAi, Window window, Options options) {

  /** Filas por pagina si no se pide otro tamano. */
  public static final int DEFAULT_SIZE = 20;
  /** Tope de filas por pagina. */
  public static final int MAX_SIZE = 100;

  /** @param number página desde cero
   * @param size filas por página */
  public record Window(int number, int size) {
    /** Valida página y tamaño. */
    public Window {
      if (number < 0) {
        throw new InvalidConsumptionParameterException("page", "page no puede ser negativa");
      }
      if (size < 1 || size > MAX_SIZE) {
        throw new InvalidConsumptionParameterException("size", "size debe estar entre 1 y " + MAX_SIZE);
      }
    }
  }

  /** @param userId usuario opcional
   * @param order orden de la tabla
   * @param groupByCourse si se agrega por cohorte */
  public record Options(UUID userId, ConsumptionOrder order, boolean groupByCourse) { }

  /** @param requestedRole rol consultado
   * @param course cohorte opcional
   * @param includeDisabled si incluye consumo sin IA
   * @param number página desde cero
   * @param length tamaño de página */
  public UserQuery(ConsumptionRole requestedRole, UUID course, boolean includeDisabled, int number, int length) {
    this(requestedRole, course, includeDisabled, new Window(number, length),
        new Options(null, ConsumptionOrder.DEFAULT, false));
  }

  /** @param sort orden de la tabla
   * @param user usuario opcional
   * @param courses si se agrega por curso
   * @return consulta con filtros del informe */
  public UserQuery report(String sort, String user, boolean courses) {
    ConsumptionOrder requested = ConsumptionOrder.parse(sort);
    if (courses && requested.column() == ConsumptionOrder.Column.USER) {
      throw new InvalidConsumptionParameterException("sort", "No se puede ordenar cursos por usuario");
    }
    return new UserQuery(role, courseCohortId, includeNonAi, window,
        new Options(uuid("user_id", user), requested, courses));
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
        uuid("course_cohort_id", courseText),
        ConsumptionFilter.parseIncludeNonAi(includeNonAiText),
        number("page", pageText, 0),
        number("size", sizeText, DEFAULT_SIZE));
  }

  /** @return número de la página, desde cero */
  public int page() {
    return window.number();
  }

  /** @return filas por página */
  public int size() {
    return window.size();
  }

  /** @return usuario opcional del detalle */
  public UUID userId() {
    return options.userId();
  }

  /** @return orden solicitado */
  public ConsumptionOrder order() {
    return options.order();
  }

  /** @return si la consulta agrupa los resultados por cohorte */
  public boolean groupByCourse() {
    return options.groupByCourse();
  }

  /** @return filas que se saltean antes de esta pagina */
  public long offset() {
    return (long) page() * size();
  }

  private static UUID uuid(String field, String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(text.trim());
    } catch (IllegalArgumentException exception) {
      throw new InvalidConsumptionParameterException(
          field, field + " debe ser un UUID", exception);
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
