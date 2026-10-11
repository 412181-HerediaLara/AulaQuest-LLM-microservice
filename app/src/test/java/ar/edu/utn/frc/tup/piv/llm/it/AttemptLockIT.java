package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** El candado por intento contra Postgres real: dos transacciones sobre el mismo intento no se
 * pisan, y sobre intentos distintos no se esperan. */
class AttemptLockIT extends AbstractIntegrationIT {

  @Autowired private PublishedEvaluationRepository published;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void aSecondTransactionOnTheSameAttemptWaitsForTheFirstToFinish() throws Exception {
    UUID attemptId = UUID.randomUUID();
    var holding = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<?> first = pool.submit(() -> inTransaction(attemptId, holding, release));
      assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();

      Future<?> second = pool.submit(() -> inTransaction(attemptId, null, null));
      Thread.sleep(500);
      assertThat(second.isDone()).as("espera el candado del primero").isFalse();

      release.countDown();
      first.get(10, TimeUnit.SECONDS);
      second.get(10, TimeUnit.SECONDS);
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
  }

  @Test
  void transactionsOnDifferentAttemptsDoNotWaitForEachOther() throws Exception {
    var holding = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      pool.submit(() -> inTransaction(UUID.randomUUID(), holding, release));
      assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();

      Future<?> other = pool.submit(() -> inTransaction(UUID.randomUUID(), null, null));

      other.get(5, TimeUnit.SECONDS);
    } finally {
      release.countDown();
      pool.shutdownNow();
    }
  }

  private void inTransaction(UUID attemptId, CountDownLatch holding, CountDownLatch release) {
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              published.lockAttempt(attemptId);
              if (holding != null) {
                holding.countDown();
              }
              if (release != null) {
                try {
                  release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                  Thread.currentThread().interrupt();
                }
              }
            });
  }
}
