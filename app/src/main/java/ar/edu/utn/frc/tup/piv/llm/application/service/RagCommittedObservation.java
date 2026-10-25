package ar.edu.utn.frc.tup.piv.llm.application.service;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Publica observaciones únicamente para cambios confirmados. */
public final class RagCommittedObservation {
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
        observation.run();
      }
    });
  }
}
