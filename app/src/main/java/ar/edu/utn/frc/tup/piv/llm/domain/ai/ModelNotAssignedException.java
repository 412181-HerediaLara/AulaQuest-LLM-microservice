package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** La función no tiene modelo asignado o está deshabilitada: es un estado de
 * configuración y no una caída del modelo. Sigue siendo una
 * {@link ModelUnavailableException}, así el resto de los llamadores y la API
 * (503) se comportan igual; quien lo necesita la distingue por tipo. */
public class ModelNotAssignedException extends ModelUnavailableException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle interno, nunca se devuelve al cliente */
  public ModelNotAssignedException(String message) {
    super(message);
  }
}
