package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Locale;

/** La función consultada no tiene modelo asignado: es un estado de
 * configuración, no una falla de persistencia.
 *
 * <p>Extiende {@link RuntimeException} a propósito: el traductor de Spring
 * sobre los {@code @Repository} convierte {@link IllegalStateException} y
 * {@link IllegalArgumentException} en {@code DataAccessException}. */
public class FunctionModelNotAssignedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Función que no tiene modelo asignado. */
  private final transient ModelFunction modelFunction;

  /** @param function función sin modelo asignado. */
  public FunctionModelNotAssignedException(ModelFunction function) {
    super("La función " + function.name().toLowerCase(Locale.ROOT)
        + " no tiene modelo asignado");
    this.modelFunction = function;
  }

  /** @return la función que no tiene modelo asignado. */
  public ModelFunction function() {
    return modelFunction;
  }
}
