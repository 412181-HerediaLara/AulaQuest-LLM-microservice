package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.StagedRepetitionRunner.Call;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Doubtful;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Insufficient;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringDecision.Scored;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class StagedRepetitionRunnerTest {
  private final StagedRepetitionRunner parallel = new StagedRepetitionRunner(5, failure -> failure instanceof IllegalStateException);
  private final StagedRepetitionRunner serial = new StagedRepetitionRunner(1, failure -> failure instanceof IllegalStateException);

  @AfterEach
  void close() {
    parallel.close();
    serial.close();
  }

  private static Call<Integer> score(int number, int value) {
    return Call.valid(number, new Repetition(Map.of("A", value), value));
  }

  @Test
  void twoThatAgreeMakeExactlyTwoCalls() {
    var calls = new AtomicInteger();
    IntFunction<Call<Integer>> invoker = number -> {
      calls.incrementAndGet();
      return score(number, 70);
    };

    var execution = parallel.run(StagedScoringRule.defaults(), invoker);

    assertThat(calls).hasValue(2);
    assertThat(execution.decision()).isEqualTo(new Scored(70, Map.of("A", 70), 2, false));
    assertThat(execution.fatalFailure()).isNull();
  }

  @Test
  void disagreementLaunchesTheRemainingThreeInTheSecondBatch() {
    var calls = new AtomicInteger();
    int[] values = {52, 66, 58, 60, 62};
    IntFunction<Call<Integer>> invoker = number -> {
      calls.incrementAndGet();
      return score(number, values[number]);
    };

    var execution = parallel.run(StagedScoringRule.defaults(), invoker);

    assertThat(calls).hasValue(5);
    assertThat(execution.decision()).isEqualTo(new Scored(60, Map.of("A", 60), 5, true));
  }

  @Test
  void resultsComeInTheOrderOfTheCallNumberEvenIfTheyFinishOutOfOrder() {
    int[] values = {10, 90, 50, 52, 48};
    IntFunction<Call<Integer>> invoker = number -> {
      sleep(number == 0 ? 60 : 1);
      return score(number, values[number]);
    };

    var execution = parallel.run(StagedScoringRule.defaults(), invoker);

    assertThat(execution.calls()).extracting(Call::value).containsExactly(0, 1, 2, 3, 4);
  }

  @Test
  void theFirstBatchRunsInParallelBoundedByTheConcurrency() {
    var bounded = new StagedRepetitionRunner(2, failure -> true);
    var probe = new InFlightProbe(2);
    IntFunction<Call<Integer>> invoker = number -> {
      probe.pass();
      return score(number, 70);
    };
    try {
      bounded.run(StagedScoringRule.fixed(5, 15), invoker);
    } finally {
      bounded.close();
    }

    // Exactamente 2: llegaron a correr dos juntas (si no, la sonda no se abre) y nunca una tercera.
    assertThat(probe.peak()).isEqualTo(2);
  }

  @Test
  void theFirstTwoCallsReallyRunAtTheSameTime() throws Exception {
    var both = new CountDownLatch(2);
    IntFunction<Call<Integer>> invoker = number -> {
      both.countDown();
      try {
        assertThat(both.await(5, TimeUnit.SECONDS)).isTrue();
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      }
      return score(number, 70);
    };

    assertThat(parallel.run(StagedScoringRule.defaults(), invoker).calls()).hasSize(2);
  }

  @Test
  void theCallContextTravelsToTheWorkerThreads() {
    var attribution = new AiCallAttribution(AiCallDomain.PLATFORM, UUID.randomUUID(), null);
    Map<Integer, Object> seen = new ConcurrentHashMap<>();
    IntFunction<Call<Integer>> invoker = number -> {
      seen.put(number, AiCallScope.current());
      return score(number, 70);
    };

    AiCallScope.with(attribution, () -> parallel.run(StagedScoringRule.defaults(), invoker));

    assertThat(seen.values()).containsExactly(attribution, attribution);
  }

  @Test
  void anInvalidResponseIsReplacedUpToTheMaximum() {
    var calls = new AtomicInteger();
    IntFunction<Call<Integer>> invoker = number -> {
      calls.incrementAndGet();
      return number == 0 ? Call.invalid(number) : score(number, 70);
    };

    var execution = parallel.run(StagedScoringRule.defaults(), invoker);

    assertThat(calls).hasValue(3);
    assertThat(execution.decision()).isInstanceOf(Scored.class);
    assertThat(execution.validRepetitions()).hasSize(2);
  }

  @Test
  void ifNothingWorksTheDecisionIsInsufficientAfterTheMaximum() {
    var calls = new AtomicInteger();
    IntFunction<Call<Integer>> invoker = number -> {
      calls.incrementAndGet();
      return Call.invalid(number);
    };

    var execution = parallel.run(StagedScoringRule.defaults(), invoker);

    assertThat(calls).hasValue(5);
    assertThat(execution.decision()).isEqualTo(new Insufficient(0));
  }

  @Test
  void stillDoubtfulWithFiveIsReported() {
    int[] values = {10, 90, 20, 80, 50};

    var execution = serial.run(StagedScoringRule.defaults(), number -> score(number, values[number]));

    assertThat(execution.decision()).isInstanceOf(Doubtful.class);
  }

  @Test
  void aFatalFailureStopsTheSerialRunWithoutMoreCalls() {
    var calls = new AtomicInteger();
    IntFunction<Call<Integer>> invoker = number -> {
      calls.incrementAndGet();
      throw new IllegalStateException("boom");
    };

    var execution = serial.run(StagedScoringRule.fixed(5, 15), invoker);

    assertThat(calls).hasValue(1);
    assertThat(execution.fatalFailure()).hasMessage("boom");
    assertThat(execution.decision()).isInstanceOf(Insufficient.class);
  }

  @Test
  void aFatalFailureCancelsTheCallsStillInFlight() throws Exception {
    var started = new CountDownLatch(1);
    var interrupted = new CountDownLatch(1);
    IntFunction<Call<Integer>> invoker = number -> {
      if (number == 0) {
        throw new IllegalStateException("boom");
      }
      started.countDown();
      try {
        Thread.sleep(30_000);
      } catch (InterruptedException cancelled) {
        interrupted.countDown();
        Thread.currentThread().interrupt();
      }
      return score(number, 70);
    };

    var execution = parallel.run(StagedScoringRule.fixed(3, 15), invoker);

    assertThat(execution.fatalFailure()).hasMessage("boom");
    assertThat(execution.calls()).hasSize(1);
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void aProviderLikeFailureIsAnInvalidRepetitionNotAFatalOne() {
    IntFunction<Call<Integer>> invoker = number ->
        number == 0 ? Call.failed(new IllegalArgumentException("provider")) : score(number, 70);

    var execution = parallel.run(StagedScoringRule.defaults(), invoker);

    assertThat(execution.fatalFailure()).isNull();
    assertThat(execution.calls()).hasSize(3);
    assertThat(execution.calls().get(0).failure()).hasMessage("provider");
  }

  @Test
  void anExceptionThrownByTheInvokerCountsAsAFailedCall() {
    var execution = serial.run(StagedScoringRule.defaults(), number -> {
      if (number == 0) {
        throw new IllegalArgumentException("x");
      }
      return score(number, 70);
    });

    assertThat(execution.calls().get(0).failure()).isInstanceOf(IllegalArgumentException.class);
    assertThat(execution.decision()).isInstanceOf(Scored.class);
  }

  @Test
  void callsAreNumberedFromZeroAcrossBatches() {
    var numbers = new ConcurrentHashMap<Integer, Boolean>();
    int[] values = {10, 90, 50, 52, 48};
    parallel.run(StagedScoringRule.defaults(), number -> {
      numbers.put(number, true);
      return score(number, values[number]);
    });

    assertThat(numbers.keySet()).containsExactlyInAnyOrder(0, 1, 2, 3, 4);
  }

  @Test
  void concurrencyBelowOneIsRejected() {
    assertThatThrownBy(() -> new StagedRepetitionRunner(0, failure -> true)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void anInterruptedWaitCancelsEverythingAndRestoresTheFlag() throws Exception {
    var blocked = new CountDownLatch(1);
    var result = new java.util.concurrent.atomic.AtomicReference<Throwable>();
    Thread caller = new Thread(() -> {
      try {
        parallel.run(StagedScoringRule.fixed(3, 15), number -> {
          blocked.countDown();
          sleep(30_000);
          return score(number, 70);
        });
      } catch (RuntimeException failure) {
        result.set(failure);
      }
    });
    caller.start();
    assertThat(blocked.await(5, TimeUnit.SECONDS)).isTrue();
    caller.interrupt();
    caller.join(5_000);

    assertThat(result.get()).isInstanceOf(IllegalStateException.class);
  }

  /** Sonda que mide cuántas llamadas corren a la vez sin depender del reloj. */
  // Cada llamada queda retenida hasta que haya {@code expected} en vuelo al mismo tiempo, así
  // que el máximo se alcanza aunque la máquina esté cargada y los hilos arranquen tarde. Si el
  // código las corriera en serie, la espera vence y el máximo queda por debajo del esperado.
  static final class InFlightProbe {
    /** Espera máxima a que se junten las llamadas; solo se agota si no corren en paralelo. */
    private static final long WAIT_SECONDS = 10;
    /** Retención tras juntarse, para que una llamada por encima del tope llegue a contarse. */
    private static final long HOLD_MILLIS = 50;
    private final int expected;
    private final AtomicInteger running = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();
    private final CountDownLatch reached = new CountDownLatch(1);

    /** @param expectedParam llamadas simultáneas que el código debe alcanzar y no superar */
    InFlightProbe(int expectedParam) {
      this.expected = expectedParam;
    }

    /** Se invoca desde cada llamada: la cuenta en vuelo y la retiene hasta juntar las esperadas. */
    void pass() {
      int now = running.incrementAndGet();
      peak.accumulateAndGet(now, Math::max);
      if (now >= expected) {
        reached.countDown();
      }
      try {
        if (reached.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
          Thread.sleep(HOLD_MILLIS);
        } else {
          // No se juntaron: se libera al resto para que el test falle por el máximo y no por tiempo.
          reached.countDown();
        }
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
      } finally {
        running.decrementAndGet();
      }
    }

    /** @return máximo de llamadas simultáneas observado */
    int peak() {
      return peak.get();
    }
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
  }
}
