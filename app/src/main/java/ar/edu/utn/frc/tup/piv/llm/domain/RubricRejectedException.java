package ar.edu.utn.frc.tup.piv.llm.domain;

import java.util.Map;

/**
 * Una regla de negocio de la rúbrica fue incumplida. El dominio no conoce el
 * catálogo de errores: la capa de aplicación traduce {@link Rule} a su código.
 */
public final class RubricRejectedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Regla de la rúbrica que se incumplió. */
  private final Rule failedRule;
  /** Datos variables de la regla (límites, clave de la dimensión). */
  private final transient Map<String, Object> ruleParams;

  /** Crea la falla.
   * @param ruleParam regla incumplida
   * @param message detalle para humanos
   * @param paramsParam datos variables de la regla */
  public RubricRejectedException(Rule ruleParam, String message, Map<String, Object> paramsParam) {
    super(message);
    this.failedRule = ruleParam;
    this.ruleParams = Map.copyOf(paramsParam);
  }

  /** @return regla incumplida */
  public Rule rule() {
    return failedRule;
  }

  /** @return datos variables de la regla */
  public Map<String, Object> params() {
    return ruleParams;
  }

  /** Reglas que valida {@link RubricValidator}. */
  public enum Rule {
    /** La cantidad o las claves de las dimensiones no son válidas. */
    DIMENSIONS_INVALID,
    /** El peso de una dimensión o el total de los pesos no son válidos. */
    WEIGHTS_INVALID
  }
}
