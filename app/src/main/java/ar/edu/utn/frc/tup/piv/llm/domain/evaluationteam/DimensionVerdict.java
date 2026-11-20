package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.List;

/** Lo que un evaluador decidió para una dimensión: nivel, puntaje y la cita que
 * lo justifica. Sin cita no hay nivel, así que no existe un veredicto sin ella.
 * Además deja las reglas que pesaron (ids de la guía base, del docente o de las
 * skills de la corrida) y una frase de justificación, ambas opcionales.
 * @param dimension clave de la dimensión de la rúbrica
 * @param level nivel o ancla elegido
 * @param score puntaje de 0 a 100
 * @param citation turno del alumno que justifica el nivel
 * @param rules ids de las reglas citadas que existen en la corrida; puede ir vacía
 * @param discardedRules ids citados que no existen en la corrida y se descartaron
 * @param justification una frase con el porqué, de hasta {@value #MAX_JUSTIFICATION} caracteres */
public record DimensionVerdict(String dimension, EvaluationLevel level, int score, TurnCitation citation,
    List<String> rules, List<String> discardedRules, String justification) {
  /** Largo máximo de la justificación, en caracteres. */
  public static final int MAX_JUSTIFICATION = 240;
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
    rules = rules == null ? List.of() : List.copyOf(rules);
    discardedRules = discardedRules == null ? List.of() : List.copyOf(discardedRules);
    justification = clip(justification);
  }

  /** Sin reglas ni justificación (el formato anterior).
   * @param dimensionParam clave de la dimensión
   * @param levelParam nivel elegido
   * @param scoreParam puntaje de 0 a 100
   * @param citationParam turno del alumno que justifica el nivel */
  public DimensionVerdict(String dimensionParam, EvaluationLevel levelParam, int scoreParam,
      TurnCitation citationParam) {
    this(dimensionParam, levelParam, scoreParam, citationParam, List.of(), List.of(), "");
  }

  /** @param raw justificación tal como la devolvió el modelo
   * @return la justificación sin espacios sobrantes y cortada al máximo; vacía si no hay */
  public static String clip(String raw) {
    String stripped = raw == null ? "" : raw.strip();
    return stripped.length() <= MAX_JUSTIFICATION ? stripped : stripped.substring(0, MAX_JUSTIFICATION).strip();
  }
}
