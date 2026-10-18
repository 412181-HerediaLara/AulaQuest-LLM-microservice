package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

/** Transacciones en memoria para tests unitarios: cuenta commits y rollbacks. */
public final class RecordingTransactionManager extends AbstractPlatformTransactionManager {
  private static final long serialVersionUID = 1L;

  private int commits;
  private int rollbacks;

  /** @param idempotency puerto (normalmente un mock)
   * @return creación idempotente sobre transacciones en memoria */
  public static IdempotentDraftCreation creation(VerificationIdempotencyPort idempotency) {
    return new IdempotentDraftCreation(
        idempotency, new ObjectMapper(), new RecordingTransactionManager());
  }

  /** @return transacciones confirmadas */
  public int commits() {
    return commits;
  }

  /** @return transacciones deshechas */
  public int rollbacks() {
    return rollbacks;
  }

  @Override
  protected Object doGetTransaction() {
    return new Object();
  }

  @Override
  protected void doBegin(Object transaction, TransactionDefinition definition) {
    // Sin recurso real.
  }

  @Override
  protected void doCommit(DefaultTransactionStatus status) {
    commits++;
  }

  @Override
  protected void doRollback(DefaultTransactionStatus status) {
    rollbacks++;
  }
}
