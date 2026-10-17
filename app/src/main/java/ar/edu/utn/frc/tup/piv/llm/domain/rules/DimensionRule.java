package ar.edu.utn.frc.tup.piv.llm.domain.rules;

/** Regla que mide una dimensión del catálogo sobre el chat de un intento. */
@FunctionalInterface
public interface DimensionRule {

  /**
   * Mide la dimensión.
   *
   * @param chat evidencia del intento
   * @param params parámetros ajustables por el docente
   * @return el puntaje con su checklist, o la constancia de que no se puede medir
   */
  Measurement measure(ChatEvidence chat, RuleParams params);
}
