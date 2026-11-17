package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeast;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.inference.ExecuteInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ExpireHeldInference;
import ar.edu.utn.frc.tup.piv.llm.application.inference.ReconcileInference;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

/** El worker avanza cada operación tomada y una falla no corta el ciclo. */
class PracticalInferenceWorkerTest {
  private static final Instant NOW = Instant.parse("2026-10-22T12:00:00Z");
  private static final Duration BACKOFF = Duration.ofSeconds(60);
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
  void theSpringConstructorUsesTheConfiguredBatch() {
    var serial = new PracticalInferenceWorker(operations, execute, reconcile, expiry,
        new PracticalInferenceWorker.Batch(3, Duration.ofSeconds(1)),
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows());

    serial.dispatch();
    serial.stop();

    verify(operations).claimRunnable(3, Duration.ofSeconds(1));
  }

  @Test
  void aBatchWithoutAnyRunIsRejected() {
    assertThatThrownBy(() -> new PracticalInferenceWorker.Batch(5, BACKOFF, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void withConcurrencyTheOperationsRunAtTheSameTimeAndOnlyFreeSlotsAreClaimed() throws Exception {
    var parallel = parallel(2);
    var first = key();
    var second = key();
    var bothRunning = new CountDownLatch(2);
    var finish = new CountDownLatch(1);
    when(operations.claimRunnable(2, BACKOFF)).thenReturn(List.of(first, second));
    when(execute.execute(any())).thenAnswer(call -> {
      bothRunning.countDown();
      finish.await(5, TimeUnit.SECONDS);
      return Optional.empty();
    });

    parallel.dispatch();

    // Las dos corren a la vez: en serie, la segunda no empezaría hasta que termine la primera.
    assertThat(bothRunning.await(5, TimeUnit.SECONDS)).isTrue();
    parallel.dispatch();
    verify(operations, times(1)).claimRunnable(anyInt(), any());
    finish.countDown();
    parallel.stop();
  }

  @Test
  void aSlotIsFreeAgainOnceItsOperationEnds() {
    var parallel = parallel(2);
    var key = key();
    when(operations.claimRunnable(2, BACKOFF)).thenReturn(List.of(key));
    when(execute.execute(key)).thenReturn(Optional.empty());

    parallel.dispatch();
    verify(execute, timeout(5000)).execute(key);
    await(() -> {
      parallel.dispatch();
      verify(operations, atLeast(2)).claimRunnable(2, BACKOFF);
    });
    parallel.stop();
  }

  @Test
  void slotsReservedForOperationsThatWereNotClaimedAreReturned() throws Exception {
    var parallel = parallel(2);
    var busy = key();
    var started = new CountDownLatch(1);
    var finish = new CountDownLatch(1);
    when(operations.claimRunnable(2, BACKOFF)).thenReturn(List.of(busy));
    when(execute.execute(busy)).thenAnswer(call -> {
      started.countDown();
      finish.await(5, TimeUnit.SECONDS);
      return Optional.empty();
    });

    parallel.dispatch();
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    parallel.dispatch();

    // Una sigue corriendo: queda un solo lugar, el que se reservó de más.
    verify(operations).claimRunnable(1, BACKOFF);
    finish.countDown();
    parallel.stop();
  }

  @Test
  void aFailedClaimDoesNotLoseItsSlots() {
    var parallel = parallel(2);
    when(operations.claimRunnable(2, BACKOFF)).thenThrow(new IllegalStateException("db"))
        .thenReturn(List.of());

    assertThatThrownBy(parallel::dispatch).isInstanceOf(IllegalStateException.class);
    parallel.dispatch();

    verify(operations, times(2)).claimRunnable(2, BACKOFF);
    parallel.stop();
  }

  @Test
  void theStoredCorrelationAlsoTravelsToTheLaneThread() {
    var parallel = parallel(2);
    var key = key();
    when(operations.claimRunnable(2, BACKOFF)).thenReturn(List.of(key));
    when(operations.correlation(key)).thenReturn(Optional.of(
        new InferenceCorrelation("request-stored", "00-trace-span-01")));
    var seenRequestId = new AtomicReference<String>();
    var seenThread = new AtomicReference<String>();
    when(execute.execute(key)).thenAnswer(call -> {
      seenRequestId.set(MDC.get(TraceContext.REQUEST_ID_MDC_KEY));
      seenThread.set(Thread.currentThread().getName());
      return Optional.empty();
    });

    parallel.dispatch();

    verify(execute, timeout(5000)).execute(key);
    await(() -> assertThat(seenRequestId).hasValue("request-stored"));
    assertThat(seenThread.get()).startsWith("practical-inference-");
    parallel.stop();
  }

  @Test
  void afterStoppingNothingRunsAndTheOperationKeepsItsTurn() {
    var parallel = parallel(1 + 1);
    var key = key();
    when(operations.claimRunnable(2, BACKOFF)).thenReturn(List.of(key));

    parallel.stop();
    parallel.dispatch();
    parallel.dispatch();

    // El lugar se devuelve: el segundo ciclo vuelve a pedir los dos.
    verify(operations, times(2)).claimRunnable(2, BACKOFF);
    verify(execute, never()).execute(any());
  }

  private PracticalInferenceWorker parallel(int concurrency) {
    return new PracticalInferenceWorker(operations,
        new PracticalInferenceWorker.Steps(execute, reconcile, expiry),
        new PracticalInferenceWorker.Batch(5, BACKOFF, concurrency), Clock.fixed(NOW, ZoneOffset.UTC),
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows());
  }

  // Espera a que el hilo propio termine lo suyo, sin dormir un tiempo fijo.
  private static void await(Runnable check) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (true) {
      try {
        check.run();
        return;
      } catch (AssertionError pending) {
        if (System.nanoTime() > deadline) {
          throw pending;
        }
        Thread.onSpinWait();
      }
    }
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

  // Adenda §6.10: un aviso por curso y pasada con los prácticos que pasaron a manual.
  @Test
  void theHeldPracticalsThatExpiredAreAnnouncedPerCourseAndTheOnesThatDidNotAreNot() {
    var notices = mock(TeacherNoticePort.class);
    worker.setNotices(notices);
    UUID course = UUID.randomUUID();
    var first = new InferenceKey("practical-challenge-service", course, UUID.randomUUID());
    var second = new InferenceKey("practical-challenge-service", course, UUID.randomUUID());
    var advanced = new InferenceKey("practical-challenge-service", UUID.randomUUID(), UUID.randomUUID());
    when(operations.claimExpiredHolds(5, Duration.ofSeconds(60))).thenReturn(List.of(first, second, advanced));
    when(expiry.expire(first)).thenReturn(true);
    when(expiry.expire(second)).thenReturn(true);
    when(expiry.expire(advanced)).thenReturn(false);

    worker.expireHolds();

    verify(notices).gradingMovedToManual(isNull(), eq(course), eq(ModelFunction.PRACTICAL_GRADER), eq(2),
        anyString());
    verify(notices, times(1)).gradingMovedToManual(any(), any(), any(), anyInt(), anyString());
  }

  @Test
  void aNoticeThatFailsDoesNotUndoTheExpiryAndNothingExpiredNotifiesNobody() {
    var notices = mock(TeacherNoticePort.class);
    worker.setNotices(notices);
    var held = key();
    when(operations.claimExpiredHolds(5, Duration.ofSeconds(60))).thenReturn(List.of());
    worker.expireHolds();
    verify(notices, never()).gradingMovedToManual(any(), any(), any(), anyInt(), anyString());

    when(operations.claimExpiredHolds(5, Duration.ofSeconds(60))).thenReturn(List.of(held));
    when(expiry.expire(held)).thenReturn(true);
    org.mockito.Mockito.doThrow(new IllegalStateException("outbox caído")).when(notices)
        .gradingMovedToManual(any(), any(), any(), anyInt(), anyString());

    worker.expireHolds();

    verify(expiry).expire(held);
  }
}
