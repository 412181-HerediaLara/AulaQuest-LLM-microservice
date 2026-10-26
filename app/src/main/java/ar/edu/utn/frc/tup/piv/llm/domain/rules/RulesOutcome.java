package ar.edu.utn.frc.tup.piv.llm.domain.rules;

/** Resultado de evaluar un intento con reglas: una nota o un diferimiento. */
public sealed interface RulesOutcome {

  /**
   * Hay nota para publicar.
   *
   * @param evaluation la nota calculada
   */
  record Scored(RulesEvaluation evaluation) implements RulesOutcome { }

  /**
   * No hay nada medible: el intento se guarda y se reintenta.
   *
   * @param reason motivo, sin texto del alumno
   */
  record Deferred(String reason) implements RulesOutcome { }
}
