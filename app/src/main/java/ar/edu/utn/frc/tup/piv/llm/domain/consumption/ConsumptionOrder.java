package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.util.Locale;

/** Orden permitido en el informe de consumo.
 * @param column columna elegida
 * @param descending si se ordena de mayor a menor */
public record ConsumptionOrder(Column column, boolean descending) {
  /** Orden de los clientes que solo envían la página. */
  public static final ConsumptionOrder DEFAULT = new ConsumptionOrder(Column.CONSUMED, true);

  /** Columnas del informe. */
  public enum Column {
    /** Nombre de profesor. */
    USER,
    /** Nombre de cohorte. */
    COURSE,
    /** Monto asignado. */
    ALLOCATED,
    /** Costo consumido. */
    CONSUMED,
    /** Saldo restante. */
    REMAINING,
    /** Cantidad de llamadas. */
    CALLS,
    /** Cantidad de tokens. */
    TOKENS
  }

  /** @param text columna y dirección separadas por coma
   * @return orden validado o predeterminado */
  public static ConsumptionOrder parse(String text) {
    if (text == null || text.isBlank()) {
      return DEFAULT;
    }
    String[] parts = text.split(",", -1);
    if (parts.length != 2 || !("asc".equals(parts[1]) || "desc".equals(parts[1]))) {
      throw invalidSort(null);
    }
    try {
      return new ConsumptionOrder(Column.valueOf(parts[0].toUpperCase(Locale.ROOT)), "desc".equals(parts[1]));
    } catch (IllegalArgumentException failure) {
      throw invalidSort(failure);
    }
  }

  private static InvalidConsumptionParameterException invalidSort(IllegalArgumentException cause) {
    return new InvalidConsumptionParameterException(
        "sort", "sort debe ser una columna válida seguida de asc o desc", cause);
  }
}
