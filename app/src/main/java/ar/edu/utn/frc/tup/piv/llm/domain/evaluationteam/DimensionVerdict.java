package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.List;
import java.util.Objects;

// Lo que un evaluador decidió para una dimensión: nivel, puntaje y la cita que
// lo justifica (sin cita no hay nivel, así que no existe un veredicto sin ella),
// más las reglas que pesaron (ids de la guía base, del docente o de las skills)
// y una frase de justificación, ambas opcionales. Componentes: dimension (clave
// de la rúbrica), level (nivel o ancla elegido), score (0 a 100), citation
// (turno del alumno), rules (ids citados que existen en la corrida),
// discardedRules (ids citados que no existen) y justification (una frase de
// hasta MAX_JUSTIFICATION caracteres). `//` y no Javadoc: PMD CommentSize.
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
    rules = List.copyOf(Objects.requireNonNullElse(rules, List.of()));
    discardedRules = List.copyOf(Objects.requireNonNullElse(discardedRules, List.of()));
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
   * @return la justificación sin espacios y cortada al máximo; vacía si no */
  public static String clip(String raw) {
    String stripped = raw == null ? "" : raw.strip();
    return stripped.length() <= MAX_JUSTIFICATION ? stripped : stripped.substring(0, MAX_JUSTIFICATION).strip();
  }
}
