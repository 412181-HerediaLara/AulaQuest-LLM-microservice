package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Un reintento concurrente con la misma clave espera a que el primero confirme. */
class IdempotencyKeyLockIT extends AbstractIntegrationIT {
  private static final String OPERATION = "it-key-lock";
  // request_hash es CHAR(64): una huella más corta vuelve con espacios y no coincide.
  private static final String HASH = "a".repeat(64);

  @Autowired private IdempotencyRepository idempotency;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void aConcurrentReplayOfACompletedKeyWaitsForTheTransactionHoldingIt() throws Exception {
    var transactions = new TransactionTemplate(transactionManager);
    var actor = new CallerIdentity("gateway", UUID.randomUUID(), null, null);
    UUID key = UUID.randomUUID(), first = UUID.randomUUID(), second = UUID.randomUUID();
    idempotency.replay(OPERATION, actor, key, HASH);
    idempotency.complete(OPERATION, actor, key, first, stored(first));

    var locked = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var holder = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
      idempotency.replay(OPERATION, actor, key, HASH);
      locked.countDown();
      await(release);
      // Como al recrear un borrador borrado: la clave pasa a responder por otro.
      idempotency.complete(OPERATION, actor, key, second, stored(second));
    }));
    assertThat(locked.await(10, TimeUnit.SECONDS)).as("holder: %s", holder).isTrue();

    CompletableFuture<Optional<JsonNode>> retry = CompletableFuture.supplyAsync(
        () -> transactions.execute(status -> idempotency.replay(OPERATION, actor, key, HASH)));
    Thread.sleep(500);
    assertThat(retry).isNotDone();

    release.countDown();
    holder.get(10, TimeUnit.SECONDS);
    assertThat(retry.get(10, TimeUnit.SECONDS)).contains(stored(second));
  }

  private JsonNode stored(UUID id) {
    return json.createObjectNode().put("id", id.toString());
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }
}
