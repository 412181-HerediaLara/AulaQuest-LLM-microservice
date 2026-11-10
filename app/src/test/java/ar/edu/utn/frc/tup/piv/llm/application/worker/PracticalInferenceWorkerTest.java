package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.inference.ExecuteInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ExpireHeldInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ReconcileInference;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceCorrelation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** El worker avanza cada operación tomada y una falla no corta el ciclo. */
class PracticalInferenceWorkerTest {
  private static final Instant NOW = Instant.parse("2026-10-22T12:00:00Z");
  private final InferenceOperationRepository operations = mock(InferenceOperationRepository.class);
  private final ExecuteInference execute = mock(ExecuteInference.class);
  private final ReconcileInference reconcile = mock(ReconcileInference.class);
  private final ExpireHeldInference expiry = mock(ExpireHeldInference.class);
  private final PracticalInferenceWorker worker = new PracticalInferenceWorker(operations,
      new PracticalInferenceWorker.Steps(execute, reconcile, expiry),
      new PracticalInferenceWorker.Batch(5, Duration.ofSeconds(60)), Clock.fixed(NOW, ZoneOffset.UTC),
      ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows());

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
  void anOperationWaitingForTheProviderIsExecutedAgainOnEveryTurnItIsClaimed() {
    var waiting = key();
    when(operations.claimRunnable(5, Duration.ofSeconds(60))).thenReturn(List.of(waiting));
    when(execute.execute(waiting)).thenReturn(Optional.empty());

    worker.dispatch();
    worker.dispatch();

    verify(execute, times(2)).execute(waiting);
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
  void theStoredCorrelationIsPropagatedWhileTheOperationRuns() {
    var key = key();
    when(operations.claimRunnable(5, Duration.ofSeconds(60))).thenReturn(List.of(key));
    when(operations.correlation(key)).thenReturn(Optional.of(
        new InferenceCorrelation("request-stored", "00-trace-span-01")));
    var seenRequestId = new AtomicReference<String>();
    var seenTraceparent = new AtomicReference<String>();
    when(execute.execute(key)).thenAnswer(call -> {
      seenRequestId.set(MDC.get(TraceContext.REQUEST_ID_MDC_KEY));
      seenTraceparent.set(MDC.get(TraceContext.TRACEPARENT_MDC_KEY));
      return Optional.empty();
    });

    worker.dispatch();

    assertThat(seenRequestId).hasValue("request-stored");
    assertThat(seenTraceparent).hasValue("00-trace-span-01");
    assertThat(MDC.get(TraceContext.REQUEST_ID_MDC_KEY)).isNull();
    assertThat(MDC.get(TraceContext.TRACEPARENT_MDC_KEY)).isNull();
  }

  @Test
  void theSpringConstructorBuildsItsBatch() {
    new PracticalInferenceWorker(operations, execute, reconcile, expiry, 3, Duration.ofSeconds(1),
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows()).dispatch();

    verify(operations).claimRunnable(3, Duration.ofSeconds(1));
  }

  @Test
  void anExpiredHoldIsClosedUnderTheOrganizationOfItsCourse() {
    var held = key();
    var broken = key();
    when(operations.claimExpiredHolds(5, Duration.ofSeconds(60))).thenReturn(List.of(broken, held));
    when(expiry.expire(broken)).thenThrow(new IllegalStateException("db"));

    worker.expireHolds();

    verify(expiry).expire(held);
  }
}
