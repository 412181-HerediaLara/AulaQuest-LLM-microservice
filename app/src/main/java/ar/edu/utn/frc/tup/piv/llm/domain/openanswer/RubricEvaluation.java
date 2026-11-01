package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.List;
import java.util.Objects;

// Evaluación de una respuesta abierta con la rúbrica del docente (registro
// 2026-10-23). Es una sugerencia: el docente confirma siempre. Con criterios
// (registro 2026-10-31) trae el puntaje de cada uno; una evaluación guardada
// antes llega sin ellos y se lee con la lista vacía.
// `//` y no Javadoc: PMD CommentSize topa el Javadoc en 6 líneas.
// - correct: si la respuesta cumple la rúbrica.
// - score: puntaje sugerido, de 0 a 1; no es una nota.
// - justification: por qué, solo para el docente.
// - model y promptVersion: qué lo produjo.
// - criteria: puntaje de cada criterio; vacía sin criterios.
public record RubricEvaluation(
    boolean correct,
    double score,
    String justification,
    String model,
    String promptVersion,
    List<CriterionScore> criteria) {

  /** Largo máximo de la justificación, en code points. */
  public static final int JUSTIFICATION_MAX_CHARS = 2000;

  /** Evaluación sin criterios: la rúbrica es un solo texto.
   * @param correctParam si la respuesta cumple la rúbrica
   * @param scoreParam puntaje sugerido, de 0 a 1
   * @param justificationParam por qué, solo para el docente
   * @param modelParam modelo que produjo el resultado
   * @param promptVersionParam versión del prompt base */
  public RubricEvaluation(boolean correctParam, double scoreParam, String justificationParam, String modelParam,
      String promptVersionParam) {
    this(correctParam, scoreParam, justificationParam, modelParam, promptVersionParam, List.of());
  }

  /** Exige un puntaje de 0 a 1, una justificación acotada, la trazabilidad y
   * criterios sin repetir.
   * @throws IllegalArgumentException si algún valor sale de rango */
  public RubricEvaluation {
    criteria = criteria == null ? List.of() : List.copyOf(criteria);
    if (criteria.stream().map(CriterionScore::key).distinct().count() != criteria.size()) {
      throw new IllegalArgumentException("Cada criterio se puntúa una sola vez");
    }
    if (Double.isNaN(score) || score < 0 || score > 1) {
      throw new IllegalArgumentException("El puntaje de la rúbrica va de 0 a 1");
    }
    if (justification == null || justification.isBlank()
        || justification.codePointCount(0, justification.length()) > JUSTIFICATION_MAX_CHARS) {
      throw new IllegalArgumentException(
          "La justificación es obligatoria y tiene hasta " + JUSTIFICATION_MAX_CHARS + " caracteres");
    }
    Objects.requireNonNull(model, "model");
    Objects.requireNonNull(promptVersion, "promptVersion");
  }
}
