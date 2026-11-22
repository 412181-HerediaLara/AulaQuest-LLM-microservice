package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Locale;

/** Orden de tabla validado contra las columnas del informe.
 * @param column columna de orden
 * @param descending dirección descendente
 * @param <C> columnas admitidas */
record TableOrder<C extends Enum<C>>(C column, boolean descending) {
  /** @param text columna y dirección separadas por una coma
   * @param defaultColumn columna predeterminada del informe
   * @param defaultDescending dirección predeterminada
   * @param <C> columnas admitidas
   * @return orden validado */
  static <C extends Enum<C>> TableOrder<C> parse(String text, C defaultColumn, boolean defaultDescending) {
    if (text == null || text.isBlank()) {
      return new TableOrder<>(defaultColumn, defaultDescending);
    }
    String[] parts = text.split(",", -1);
    if (parts.length != 2 || !("asc".equals(parts[1]) || "desc".equals(parts[1]))) {
      throw invalid(null);
    }
    try {
      C column = Enum.valueOf(defaultColumn.getDeclaringClass(), parts[0].toUpperCase(Locale.ROOT));
      return new TableOrder<>(column, "desc".equals(parts[1]));
    } catch (IllegalArgumentException unknown) {
      throw invalid(unknown);
    }
  }

  private static InvalidConsumptionParameterException invalid(IllegalArgumentException cause) {
    return new InvalidConsumptionParameterException(
        "sort", "sort debe ser una columna válida seguida de asc o desc", cause);
  }
}
