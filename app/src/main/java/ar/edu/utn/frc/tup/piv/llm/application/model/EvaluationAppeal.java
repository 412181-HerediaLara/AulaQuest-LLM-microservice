package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.UUID;

/** Apelación del alumno sobre una evaluación publicada.
 * @param id identificador de la apelación
 * @param evaluationId evaluación apelada
 * @param owner intento, cohorte y alumno que apela
 * @param reason motivo del alumno
 * @param createdAt momento de la apelación */
public record EvaluationAppeal(
    UUID id, UUID evaluationId, Owner owner, String reason, Instant createdAt) {

  /** @param attemptId intento apelado
   * @param courseCohortId cohorte del intento
   * @param learnerId alumno dueño del intento */
  public record Owner(UUID attemptId, UUID courseCohortId, UUID learnerId) { }
}
