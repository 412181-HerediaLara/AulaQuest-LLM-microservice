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
 * @param dimensions desglose por dimensión, en el orden de la rúbrica
 * @param reviewState {@code UNDER_REVIEW} si la nota está retenida */
public record LearnerEvaluation(
    UUID attemptId,
    UUID courseCohortId,
    @JsonUnwrapped Summary summary,
    JsonNode transcript,
    List<Dimension> dimensions,
    String reviewState) {

  /** Estado de revisión de una nota retenida. */
  public static final String UNDER_REVIEW = "UNDER_REVIEW";

  /** Copia el desglose para que la vista sea inmutable. */
  public LearnerEvaluation {
    dimensions = List.copyOf(dimensions);
  }

  /** Nota publicada, sin retención.
   * @param attemptIdParam intento evaluado
   * @param courseCohortIdParam cohorte del intento
   * @param summaryParam puntaje total, rúbrica y momento de la evaluación
   * @param transcriptParam transcripción evaluada, o {@code null}
   * @param dimensionsParam desglose por dimensión */
  public LearnerEvaluation(
      UUID attemptIdParam,
      UUID courseCohortIdParam,
      Summary summaryParam,
      JsonNode transcriptParam,
      List<Dimension> dimensionsParam) {
    this(attemptIdParam, courseCohortIdParam, summaryParam, transcriptParam, dimensionsParam, null);
  }

  /** Nota retenida: el alumno solo sabe que está en revisión.
   * @param attemptId intento evaluado
   * @param courseCohortId cohorte del intento
   * @return la vista sin nota, transcripción ni desglose */
  public static LearnerEvaluation underReview(UUID attemptId, UUID courseCohortId) {
    return new LearnerEvaluation(attemptId, courseCohortId, null, null, List.of(), UNDER_REVIEW);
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
