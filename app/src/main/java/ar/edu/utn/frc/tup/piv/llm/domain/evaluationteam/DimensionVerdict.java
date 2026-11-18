package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

/** Lo que un evaluador decidió para una dimensión: nivel, puntaje y la cita que
 * lo justifica. Sin cita no hay nivel, así que no existe un veredicto sin ella.
 * @param dimension clave de la dimensión de la rúbrica
 * @param level nivel o ancla elegido
 * @param score puntaje de 0 a 100
 * @param citation turno del alumno que justifica el nivel */
public record DimensionVerdict(String dimension, EvaluationLevel level, int score, TurnCitation citation) {
  /** Puntaje máximo de una dimensión. */
  private static final int MAX_SCORE = 100;

  /** Exige dimensión, nivel y cita, y un puntaje entre 0 y 100. */
  public DimensionVerdict {
    if (dimension == null || dimension.isBlank()) {
      throw new IllegalArgumentException("El veredicto necesita la dimensión");
    }
    if (level == null) {
      throw new IllegalArgumentException("El veredicto de " + dimension + " necesita un nivel");
    }
    if (citation == null) {
      throw new IllegalArgumentException("Sin cita no hay nivel: falta la de " + dimension);
    }
    if (score < 0 || score > MAX_SCORE) {
      throw new IllegalArgumentException("El puntaje de " + dimension + " debe estar entre 0 y 100");
    }
  }
}
