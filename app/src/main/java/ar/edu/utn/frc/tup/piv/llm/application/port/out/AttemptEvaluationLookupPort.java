package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Consulta y bloquea la evaluación publicada de un intento. */
public interface AttemptEvaluationLookupPort {
  /** Locks the attempt while its evaluation is resolved.
   * @param attemptId attempt to lock */
  void lockAttempt(UUID attemptId);

  /** Checks whether an evaluation already exists for the attempt.
   * @param attemptId attempt to check
   * @return whether an evaluation exists */
  boolean alreadyEvaluated(UUID attemptId);
}
