package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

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
    var sort = TableOrder.parse(text, DEFAULT.column(), DEFAULT.descending());
    return new ConsumptionOrder(sort.column(), sort.descending());
  }
}
