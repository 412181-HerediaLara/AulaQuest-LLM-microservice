package ar.edu.utn.frc.tup.piv.llm.domain.rules;

/** Tipo de dimensión: define qué puntaje recibe cuando falta evidencia. */
public enum DimensionType {
  /** Sin falta en el chat el puntaje es 100; cada falta resta puntos. */
  ABSENCE_OF_FAULT,
  /** Sin la buena práctica en un chat suficiente el puntaje es bajo. */
  GOOD_PRACTICE,
  /** Se compara contra una banda de cantidad o de ritmo. */
  RHYTHM
}
