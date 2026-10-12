package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.math.BigDecimal;

/** Reglas puras del reparto: ni menos que lo consumido ni mas que la bolsa. */
public final class AllocationRules {

  private AllocationRules() {
    // Clase utilitaria.
  }

  /** @param amount monto que se quiere asignar a un alumno
   * @param consumed lo que ese alumno ya consumio en el curso
   * @throws AmountBelowMinimumException si el monto es menor a lo consumido */
  public static void requireNotBelowConsumed(BigDecimal amount, BigDecimal consumed) {
    if (amount.compareTo(consumed) < 0) {
      throw new AmountBelowMinimumException(
          "El monto asignado no puede ser menor a lo que el alumno ya consumio", consumed);
    }
  }

  /** @param total total fijado para el curso
   * @param allocated suma asignada hoy a los alumnos
   * @param increase cuanto crece la suma con este pedido
   * @throws BudgetExceededException si la suma superaria el total */
  public static void requireRoom(BigDecimal total, BigDecimal allocated, BigDecimal increase) {
    if (allocated.add(increase).compareTo(total) > 0) {
      throw new BudgetExceededException(total.subtract(allocated));
    }
  }

  /** @param total nuevo total que se quiere fijar
   * @param allocated suma asignada hoy a los alumnos
   * @throws AmountBelowMinimumException si el total no cubre lo asignado */
  public static void requireTotalCoversAllocated(BigDecimal total, BigDecimal allocated) {
    if (total.compareTo(allocated) < 0) {
      throw new AmountBelowMinimumException(
          "El total no puede ser menor a lo que ya se asigno a los alumnos", allocated);
    }
  }
}
