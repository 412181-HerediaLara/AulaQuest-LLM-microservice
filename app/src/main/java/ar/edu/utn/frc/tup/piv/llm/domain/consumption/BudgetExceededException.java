package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import java.math.BigDecimal;

/** La suma asignada superaria el total del curso (responde 409). */
public class BudgetExceededException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Dinero que todavia se puede asignar en el curso. */
  private final BigDecimal available;

  /** @param availableUsdParam dinero disponible antes de la asignacion */
  public BudgetExceededException(BigDecimal availableUsdParam) {
    super("La suma de lo asignado superaria el total del curso");
    this.available = availableUsdParam;
  }

  /** @return dinero que todavia se puede asignar en el curso */
  public BigDecimal availableUsd() {
    return available;
  }
}
