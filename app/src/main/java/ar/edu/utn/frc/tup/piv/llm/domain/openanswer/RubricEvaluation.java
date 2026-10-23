package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.Objects;

// Evaluación de una respuesta abierta con la rúbrica del docente (registro
// 2026-10-23). Es una sugerencia: el docente confirma siempre.
/** @param correct si la respuesta cumple lo esencial de la rúbrica
 * @param score puntaje sugerido por la rúbrica, de 0 a 1; no es una nota
 * @param justification por qué, solo para el docente
 * @param model modelo que produjo el resultado
 * @param promptVersion versión del prompt base que lo produjo */
public record RubricEvaluation(
    boolean correct,
    double score,
    String justification,
    String model,
    String promptVersion) {

  /** Largo máximo de la justificación. */
  public static final int JUSTIFICATION_MAX_CHARS = 2000;

  /** Exige un puntaje de 0 a 1, una justificación acotada y la trazabilidad.
   * @throws IllegalArgumentException si algún valor sale de rango */
  public RubricEvaluation {
    if (Double.isNaN(score) || score < 0 || score > 1) {
      throw new IllegalArgumentException("El puntaje de la rúbrica va de 0 a 1");
    }
    if (justification == null || justification.isBlank()
        || justification.length() > JUSTIFICATION_MAX_CHARS) {
      throw new IllegalArgumentException(
          "La justificación es obligatoria y tiene hasta " + JUSTIFICATION_MAX_CHARS + " caracteres");
    }
    Objects.requireNonNull(model, "model");
    Objects.requireNonNull(promptVersion, "promptVersion");
  }
}
