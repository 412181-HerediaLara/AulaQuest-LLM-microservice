package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import java.util.UUID;

/** Puerto para consultar si un desafío está abierto, cerrado o no existe (H03-T1). */
public interface ChallengeStatusPort {

  /**
   * @param challengeId identificador del desafío a consultar
   * @return el estado actual del desafío
   */
  ChallengeStatus consultar(UUID challengeId);
}
