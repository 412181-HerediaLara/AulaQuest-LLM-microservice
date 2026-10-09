package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** @param attemptId intento evaluado
 * @param learnerId alumno dueño del intento
 * @param state publicado o diferido
 * @param evaluatedAt momento de la evaluación o diferimiento
 * @param outcome nota y confianza (vacío si no hay nota)
 * @param deferral reintentos y motivo (vacío si está publicado) */
public record TeacherEvaluationSummary(
    UUID attemptId,
    UUID learnerId,
    TeacherEvaluationState state,
    Instant evaluatedAt,
    Outcome outcome,
    Deferral deferral) {

  /** @param score puntaje 0-100, {@code null} si no hay nota
   * @param confidence confianza 0-1, {@code null} si no hay nota */
  public record Outcome(Integer score, BigDecimal confidence) { }

  /** @param retryCount reintentos realizados, {@code null} si está publicado
   * @param lastReason último motivo de diferimiento, {@code null} si está publicado */
  public record Deferral(Integer retryCount, String lastReason) { }
}
