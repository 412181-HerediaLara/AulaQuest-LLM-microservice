package ar.edu.utn.frc.tup.piv.llm.application.model;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** @param attemptId intento evaluado (sin confianza, prompt ni anclas: CA5)
 * @param courseCohortId cohorte del intento
 * @param summary puntaje total, rúbrica y momento de la evaluación
 * @param transcript transcripción evaluada, o {@code null} si no se guardó
 * @param dimensions desglose por dimensión, en el orden de la rúbrica */
public record LearnerEvaluation(
    UUID attemptId,
    UUID courseCohortId,
    @JsonUnwrapped Summary summary,
    JsonNode transcript,
    List<Dimension> dimensions) {

  /** Copia el desglose para que la vista sea inmutable. */
  public LearnerEvaluation {
    dimensions = List.copyOf(dimensions);
  }

  /** @param score puntaje total 0-100
   * @param rubricVersionId versión de rúbrica aplicada
   * @param evaluatedAt momento de la evaluación
   * @param currentScore nota vigente si el docente la corrigió, o {@code null} */
  public record Summary(int score, UUID rubricVersionId, Instant evaluatedAt, Integer currentScore) {

    /** Resumen de una nota sin corregir.
     * @param scoreParam puntaje total 0-100
     * @param rubricParam versión de rúbrica aplicada
     * @param evaluatedParam momento de la evaluación */
    public Summary(int scoreParam, UUID rubricParam, Instant evaluatedParam) {
      this(scoreParam, rubricParam, evaluatedParam, null);
    }
  }

  /** @param key clave de la dimensión
   * @param label nombre visible de la dimensión
   * @param weight peso de la dimensión en el total
   * @param score puntaje de la dimensión 0-100
   * @param justification justificación breve, o {@code null} si es previa */
  public record Dimension(
      String key, String label, BigDecimal weight, int score, String justification) { }
}
