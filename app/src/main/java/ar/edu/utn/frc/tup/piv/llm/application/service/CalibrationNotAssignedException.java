package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.util.UUID;

/** Un desafío no tiene calibración asignada. No debería ocurrir: la calibración
 * se crea antes que el curso. Un intento de ese desafío no se evalúa. */
public class CalibrationNotAssignedException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** @param challengeId desafío sin calibración asignada */
  public CalibrationNotAssignedException(UUID challengeId) {
    super("El desafío " + challengeId + " no tiene calibración asignada");
  }
}
