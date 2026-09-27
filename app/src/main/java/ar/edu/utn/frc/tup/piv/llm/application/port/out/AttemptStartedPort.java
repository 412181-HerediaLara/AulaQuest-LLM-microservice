package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Temporary adapter boundary for the future attempts-service event. */
public interface AttemptStartedPort {
  /** Notifica que un alumno inició su primer intento sobre un desafío,
   * disparando la ventana de congelamiento de la calibración asociada.
   * @param challengeId id del desafío sobre el que se inició el intento
   * @param attemptId id del intento iniciado */
  void firstAttemptStarted(UUID challengeId, UUID attemptId);
}
