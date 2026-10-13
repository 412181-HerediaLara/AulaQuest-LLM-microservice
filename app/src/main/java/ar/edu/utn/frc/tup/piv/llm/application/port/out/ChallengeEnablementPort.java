package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Temporary adapter boundary for the future challenges-service integration. */
public interface ChallengeEnablementPort {
  /** Habilita un desafío para un curso/cohorte, asignándole la calibración
   * activa vigente.
   * @param challengeId id del desafío a habilitar
   * @param courseId id del curso/cohorte */
  void enable(UUID challengeId, UUID courseId);
}
