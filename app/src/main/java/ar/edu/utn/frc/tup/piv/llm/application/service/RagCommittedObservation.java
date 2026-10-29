package ar.edu.utn.frc.tup.piv.llm.application.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Publica observaciones únicamente para cambios confirmados. */
public final class RagCommittedObservation {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RagCommittedObservation.class);

  private RagCommittedObservation() { }

  /** @param observation efecto de observación después del commit */
  public static void record(Runnable observation) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      observation.run();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCommit() {
        // El cambio ya se confirmó: una falla de observación no debe
        // presentarse
        // al llamador como un error de la operación.
        try {
          observation.run();
        } catch (RuntimeException observationFailure) {
          LOG.warn("Falló la observación posterior al commit [{}]",
              observationFailure.getClass().getSimpleName());
        }
      }
    });
  }
}
