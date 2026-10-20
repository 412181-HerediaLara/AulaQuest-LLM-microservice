package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Tipo de pregunta teórica; el orden desempata el reparto.
 *
 * <p>Los nombres son los del banco de teóricos ({@code ItemType}). Antes,
 * {@code SHORT_ANSWER} era {@code SINGLE_WORD} y {@code OPEN_ANSWER} era
 * {@code ESSAY}; ver {@code docs/contracts/adendas/unificacion-tipos-generador.md}.
 */
public enum QuestionType {
  /** Opción múltiple con una sola opción correcta. */
  MULTIPLE_CHOICE,
  /** Afirmación que se responde verdadero o falso. */
  TRUE_FALSE,
  /** Pregunta cuya respuesta es una única palabra. */
  SHORT_ANSWER,
  /** Pregunta de desarrollo, corregida por el docente. */
  OPEN_ANSWER
}
