package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/** Tipo de evaluación que se pide generar. */
public enum GenerationKind {
  /** Evaluación teórica: preguntas que salen del material del curso. */
  THEORY,
  /** Evaluación práctica: desafío de programación. */
  PRACTICAL
}
