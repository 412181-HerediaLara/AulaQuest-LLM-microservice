package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class RagCommittedObservationTest {
  @Test
  void observationsWaitForCommitAndRollbackDoesNotCountSuccess() {
    var calls = new AtomicInteger();
    TransactionSynchronizationManager.initSynchronization();
    try {
      RagCommittedObservation.record(calls::incrementAndGet);
      assertThat(calls).hasValue(0);
      TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCompletion(1));
      assertThat(calls).hasValue(0);
      TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCommit());
      assertThat(calls).hasValue(1);
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void aFailingObservationAfterCommitDoesNotReachTheCaller() {
    TransactionSynchronizationManager.initSynchronization();
    try {
      RagCommittedObservation.record(() -> {
        throw new IllegalStateException("metrics down");
      });
      assertThatCode(() -> TransactionSynchronizationManager.getSynchronizations()
          .forEach(s -> s.afterCommit())).doesNotThrowAnyException();
    } finally {
      TransactionSynchronizationManager.clearSynchronization();
    }
  }

  @Test
  void observationsWithoutATransactionRunImmediately() {
    var calls = new AtomicInteger();
    RagCommittedObservation.record(calls::incrementAndGet);
    assertThat(calls).hasValue(1);
  }
}
