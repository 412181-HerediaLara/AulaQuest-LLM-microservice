package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Corre una acción cuando la transacción en curso se confirma; sin
 * transacción, la corre en el acto. Sirve para lo que debe ver la política ya
 * guardada, como despertar lo retenido. */
public final class AfterCommit {
  private AfterCommit() { }

  /** @param action acción que no debe fallar al llamador */
  public static void run(Runnable action) {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      action.run();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCommit() {
        action.run();
      }
    });
  }
}
