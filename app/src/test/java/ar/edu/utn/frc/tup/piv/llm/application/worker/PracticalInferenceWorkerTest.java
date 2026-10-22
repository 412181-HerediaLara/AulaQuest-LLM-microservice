package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.inference.ExecuteInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ReconcileInference;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El worker avanza cada operación tomada y una falla no corta el ciclo. */
class PracticalInferenceWorkerTest {
  private static final Instant NOW = Instant.parse("2026-10-22T12:00:00Z");
  private final InferenceOperationRepository operations = mock(InferenceOperationRepository.class);
  private final ExecuteInference execute = mock(ExecuteInference.class);
  private final ReconcileInference reconcile = mock(ReconcileInference.class);
  private final PracticalInferenceWorker worker = new PracticalInferenceWorker(operations, execute, reconcile,
      new PracticalInferenceWorker.Batch(5, Duration.ofSeconds(60)), Clock.fixed(NOW, ZoneOffset.UTC));

  private static InferenceKey key() {
    return new InferenceKey("practical-challenge-service", UUID.randomUUID(), UUID.randomUUID());
  }

  @Test
  void aFailingOperationDoesNotStopTheOthers() {
    var broken = key();
    var fine = key();
    when(operations.claimRunnable(5, Duration.ofSeconds(60))).thenReturn(List.of(broken, fine));
    when(execute.execute(broken)).thenThrow(new IllegalStateException("db"));
    when(execute.execute(fine)).thenReturn(Optional.empty());

    worker.dispatch();

    verify(execute).execute(fine);
  }

  @Test
  void unresolvedOperationsAreReconciledAndTheRetentionIsPurged() {
    var unknown = key();
    when(operations.claimUnresolved(anyInt(), any())).thenReturn(List.of(unknown));
    when(operations.purge(NOW)).thenReturn(2).thenReturn(0);

    worker.reconcile();
    worker.purge();
    worker.purge();

    verify(reconcile).reconcile(unknown);
  }

  @Test
  void theSpringConstructorBuildsItsBatch() {
    new PracticalInferenceWorker(operations, execute, reconcile, 3, Duration.ofSeconds(1)).dispatch();

    verify(operations).claimRunnable(3, Duration.ofSeconds(1));
  }
}
