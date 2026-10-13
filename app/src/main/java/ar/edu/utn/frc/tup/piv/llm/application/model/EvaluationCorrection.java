package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.UUID;

/** @param id identificador de la corrección
 * @param target evaluación corregida
 * @param decision quién, por qué y con qué resultado
 * @param previous nota vigente antes de corregir
 * @param next nota vigente después de corregir
 * @param createdAt momento de la corrección */
public record EvaluationCorrection(
    UUID id,
    Target target,
    Decision decision,
    ScoreSnapshot previous,
    ScoreSnapshot next,
    Instant createdAt) {

  /** @param evaluationId evaluación corregida
   * @param attemptId intento de la evaluación
   * @param courseCohortId cohorte del intento
   * @param learnerId alumno dueño del intento */
  public record Target(UUID evaluationId, UUID attemptId, UUID courseCohortId, UUID learnerId) { }

  /** @param appealId apelación que resuelve, solo si el origen es APPEAL
   * @param teacherId docente que corrigió
   * @param origin motivo de la revisión
   * @param outcome corregida o mantenida
   * @param reason motivo escrito por el docente */
  public record Decision(
      UUID appealId,
      UUID teacherId,
      CorrectionOrigin origin,
      CorrectionOutcome outcome,
      String reason) { }
}
