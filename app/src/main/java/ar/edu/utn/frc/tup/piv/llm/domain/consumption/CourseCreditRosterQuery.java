package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Locale;

/** Página del padrón de créditos y actividad.
 * @param page página desde cero
 * @param size cantidad de alumnos
 * @param search fragmento de nombre
 * @param column criterio de orden
 * @param descending dirección del orden */
public record CourseCreditRosterQuery(int page, int size, String search, Column column, boolean descending) {

  /** Máximo de caracteres para el filtro de nombre. */
  private static final int MAX_SEARCH_LENGTH = 120;

  /** Orden permitido para la tabla. */
  public enum Column {
    /** Nombre visible. */
    NAME,
    /** Costo físico, incluye el subtotal conocido de costos parciales. */
    COST,
    /** Créditos asignados. */
    ALLOCATED,
    /** Créditos consumidos. */
    CONSUMED,
    /** Créditos disponibles. */
    AVAILABLE
  }

  /** Valida el rango de página y búsqueda. */
  public CourseCreditRosterQuery {
    if (page < 0) {
      throw invalid("page");
    }
    if (size < 1 || size > UserQuery.MAX_SIZE) {
      throw invalid("size");
    }
    if (search.length() > MAX_SEARCH_LENGTH) {
      throw invalid("q");
    }
  }

  /** @param page número opcional
   * @param size tamaño opcional
   * @param search texto opcional
   * @param sort columna y dirección
   * @return filtro validado */
  public static CourseCreditRosterQuery parse(String page, String size, String search, String sort) {
    int number = number("page", page, 0);
    int length = number("size", size, UserQuery.DEFAULT_SIZE);
    String term = search == null ? "" : search.strip();
    if (sort == null || sort.isBlank()) {
      return new CourseCreditRosterQuery(number, length, term, Column.NAME, false);
    }
    String[] parts = sort.split(",", -1);
    if (parts.length != 2 || !("asc".equals(parts[1]) || "desc".equals(parts[1]))) {
      throw invalid("sort");
    }
    Column column;
    try {
      column = Column.valueOf(parts[0].toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      throw new InvalidConsumptionParameterException("sort", "Columna inválida", unknown);
    }
    return new CourseCreditRosterQuery(number, length, term, column, "desc".equals(parts[1]));
  }

  /** @return desplazamiento SQL que soporta cualquier página válida */
  public long offset() {
    return (long) page * size;
  }

  private static int number(String key, String text, int fallback) {
    try {
      return text == null ? fallback : Integer.parseInt(text);
    } catch (NumberFormatException malformed) {
      throw new InvalidConsumptionParameterException(key, "Parámetro inválido: " + key, malformed);
    }
  }

  private static InvalidConsumptionParameterException invalid(String key) {
    return new InvalidConsumptionParameterException(key, "Parámetro inválido: " + key);
  }
}
