package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.List;
import java.util.Objects;

// Evaluación de una respuesta abierta con la rúbrica del docente (registro
// 2026-10-23). Es una sugerencia: el docente confirma siempre. Con criterios
// (registro 2026-10-31) trae el puntaje de cada uno; con penalizaciones
// (registro 2026-11-12), lo que descontó cada una. Una evaluación guardada
// antes llega sin ellos y se lee con las listas vacías.
// `//` y no Javadoc: PMD CommentSize topa el Javadoc en 6 líneas.
// - correct: si cumple la rúbrica (con penalizaciones, sobre el neto).
// - score: puntaje sugerido, de 0 a 1; no es una nota. Con penalizaciones,
//   el neto.
// - justification: por qué, solo para el docente.
// - model y promptVersion: qué lo produjo.
// - criteria: puntaje de cada criterio; vacía sin criterios.
// - rubricScore: puntaje de la rúbrica antes de penalizar; null sin
//   penalizaciones.
// - penalties: descuento de cada penalización; vacía sin penalizaciones.
public record RubricEvaluation(
    boolean correct,
    double score,
    String justification,
    String model,
    String promptVersion,
    List<CriterionScore> criteria,
    Double rubricScore,
    List<PenaltyScore> penalties) {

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

  // Evaluación sin penalizaciones (antes del registro 2026-11-12).
  /** @param correctParam si la respuesta cumple la rúbrica
   * @param scoreParam puntaje sugerido, de 0 a 1
   * @param justificationParam por qué, solo para el docente
   * @param modelParam modelo que produjo el resultado
   * @param promptVersionParam versión del prompt base
   * @param criteriaParam puntaje de cada criterio; vacía sin criterios */
  public RubricEvaluation(boolean correctParam, double scoreParam, String justificationParam, String modelParam,
      String promptVersionParam, List<CriterionScore> criteriaParam) {
    this(correctParam, scoreParam, justificationParam, modelParam, promptVersionParam, criteriaParam, null,
        List.of());
  }

  /** Exige un puntaje de 0 a 1, una justificación acotada, la trazabilidad,
   * criterios y penalizaciones sin repetir y, con penalizaciones, el puntaje
   * de la rúbrica de 0 a 1 y nunca menor que el neto.
   * @throws IllegalArgumentException si algún valor sale de rango */
  public RubricEvaluation {
    criteria = criteria == null ? List.of() : List.copyOf(criteria);
    penalties = penalties == null ? List.of() : List.copyOf(penalties);
    if (criteria.stream().map(CriterionScore::key).distinct().count() != criteria.size()) {
      throw new IllegalArgumentException("Cada criterio se puntúa una sola vez");
    }
    if (penalties.stream().map(PenaltyScore::key).distinct().count() != penalties.size()) {
      throw new IllegalArgumentException("Cada penalización se evalúa una sola vez");
    }
    if (Double.isNaN(score) || score < 0 || score > 1) {
      throw new IllegalArgumentException("El puntaje de la rúbrica va de 0 a 1");
    }
    checkRubricScore(score, rubricScore, penalties);
    if (justification == null || justification.isBlank()
        || justification.codePointCount(0, justification.length()) > JUSTIFICATION_MAX_CHARS) {
      throw new IllegalArgumentException(
          "La justificación es obligatoria y tiene hasta " + JUSTIFICATION_MAX_CHARS + " caracteres");
    }
    Objects.requireNonNull(model, "model");
    Objects.requireNonNull(promptVersion, "promptVersion");
  }

  // rubricScore viaja si y solo si hay penalizaciones, y el neto nunca lo supera.
  private static void checkRubricScore(double score, Double rubricScore, List<PenaltyScore> penalties) {
    if (penalties.isEmpty() != (rubricScore == null)) {
      throw new IllegalArgumentException("El puntaje de la rúbrica viaja solo con penalizaciones");
    }
    if (rubricScore != null
        && (rubricScore.isNaN() || rubricScore < 0 || rubricScore > 1 || score > rubricScore)) {
      throw new IllegalArgumentException("El puntaje de la rúbrica va de 0 a 1 y no es menor que el neto");
    }
  }
}
