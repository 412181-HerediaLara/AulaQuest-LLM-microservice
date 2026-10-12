package ar.edu.utn.frc.tup.piv.llm.application.model;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import java.util.UUID;

/** Payload de {@code SCORE_CORRECTED}: nota vigente tras corregir, sin motivo.
 * @param identity intento, cohorte y alumno
 * @param details corrección y nota nueva */
public record ScoreCorrectedEvent(
    @JsonUnwrapped Identity identity, @JsonUnwrapped Details details) {

  /** @param attemptId intento corregido
   * @param courseCohortId cohorte del intento
   * @param learnerId alumno del intento */
  public record Identity(
      @JsonProperty("attempt_id") UUID attemptId,
      @JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonProperty("learner_id") UUID learnerId) { }

  /** @param correctionId corrección que originó el evento
   * @param rubricVersionId versión de rúbrica de la evaluación
   * @param previousScore nota vigente antes de la corrección
   * @param score nota vigente después de la corrección
   * @param dimensions puntaje por dimensión después de la corrección
   * @param origin motivo de la revisión */
  public record Details(
      @JsonProperty("correction_id") UUID correctionId,
      @JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("previous_score") int previousScore,
      int score,
      Map<String, Integer> dimensions,
      String origin) { }
}
