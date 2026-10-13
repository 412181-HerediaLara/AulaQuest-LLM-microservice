package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Se agotó el presupuesto (llamadas o costo) de una función de IA en el
 * período vigente. */
public final class BudgetExceededException extends RuntimeException {
  private static final long serialVersionUID = 1L;
  /** Función de IA cuyo presupuesto se agotó. */
  private final ModelFunction functionValue;

  /** @param functionParam función de IA cuyo presupuesto se agotó
   * @param message detalle del límite excedido */
  public BudgetExceededException(ModelFunction functionParam, String message) {
    super(message);
    this.functionValue = functionParam;
  }

  /** @return la función de IA cuyo presupuesto se agotó */
  public ModelFunction function() {
    return functionValue;
  }
}
