package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.UUID;

/** Fila del listado docente de apelaciones.
 * @param appeal apelación registrada
 * @param status estado derivado de su corrección
 * @param originalScore nota original de la evaluación apelada */
public record AppealSummary(EvaluationAppeal appeal, AppealStatus status, int originalScore) {

  /** @return momento de la apelación */
  public Instant createdAt() {
    return appeal.createdAt();
  }

  /** @return intento apelado */
  public UUID attemptId() {
    return appeal.owner().attemptId();
  }
}
