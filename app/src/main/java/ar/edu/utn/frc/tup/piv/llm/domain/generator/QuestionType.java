package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/** Tipo de pregunta teórica; el orden desempata el reparto. */
public enum QuestionType {
  /** Opción múltiple con una sola opción correcta. */
  MULTIPLE_CHOICE,
  /** Afirmación que se responde verdadero o falso. */
  TRUE_FALSE,
  /** Pregunta cuya respuesta es una única palabra. */
  SINGLE_WORD,
  /** Pregunta de desarrollo, corregida por el docente. */
  ESSAY
}
