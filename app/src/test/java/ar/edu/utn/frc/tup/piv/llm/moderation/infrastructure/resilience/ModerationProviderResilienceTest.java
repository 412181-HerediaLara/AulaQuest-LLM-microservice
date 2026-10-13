package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * H04-04: breaker por proveedor, timeout de 300 ms y disponibilidad. CA3 (breaker abierto ⇒ no
 * recibe llamadas) y la lógica de falla/timeout.
 */
class ModerationProviderResilienceTest {

  private ModerationProviderResilience resilience(
      long timeoutMs, int minimumCalls, float failureRate, long openWaitMs) {
    return new ModerationProviderResilience(timeoutMs, minimumCalls, failureRate, openWaitMs, new SimpleMeterRegistry());
  }

  @Test
  void availableProviderReturnsTrueAndAllowsExecution() {
    ModerationProviderResilience r = resilience(300, 5, 50, 30000);

    assertThat(r.isAvailable("omni")).isTrue();
    Integer result = r.execute("omni", () -> 42);
    assertThat(result).isEqualTo(42);
  }

  /**
   * Must fail if the calls run on the common ForkJoin pool: with more simultaneous candidates than its threads,
   * the queued ones would pass the 300 ms limit although each provider answers in 200 ms.
   */
  @Test
  void simultaneousCallsDoNotQueueBehindEachOther() throws Exception {
    ModerationProviderResilience r = resilience(300, 100, 50, 30000);
    int simultaneous = java.util.concurrent.ForkJoinPool.getCommonPoolParallelism() + 4;
    java.util.concurrent.ExecutorService callers = java.util.concurrent.Executors.newFixedThreadPool(simultaneous);
    try {
      java.util.List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
      for (int i = 0; i < simultaneous; i++) {
        results.add(callers.submit(() -> r.execute("omni", () -> {
          sleep(200);
          return 1;
        })));
      }
      for (java.util.concurrent.Future<Integer> result : results) {
        assertThat(result.get()).isEqualTo(1);
      }
    } finally {
      callers.shutdownNow();
    }
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Test
  void openBreakerMakesProviderUnavailableWithoutExecuting() {
    ModerationProviderResilience r = resilience(300, 2, 50, 30000);
    AtomicInteger calls = new AtomicInteger();

    // 2 fallas consecutivas => supera minimum-calls=2 con 100% de fallas => breaker se abre.
    Integer first = r.execute("omni", () -> {
      calls.incrementAndGet();
      throw new RuntimeException("boom");
    });
    assertThat(first).isNull();
    Integer second = r.execute("omni", () -> {
      calls.incrementAndGet();
      throw new RuntimeException("boom");
    });
    assertThat(second).isNull();

    assertThat(r.stateOf("omni")).isEqualTo(CircuitBreaker.State.OPEN);
    assertThat(r.isAvailable("omni")).isFalse();

    // Con el breaker abierto no se ejecuta la llamada.
    Integer after = r.execute("omni", () -> {
      calls.incrementAndGet();
      return 1;
    });
    assertThat(after).isNull();
    assertThat(calls).hasValue(2);
  }

  @Test
  void timeoutAboveLimitDegradesAndCountsAsFailure() {
    ModerationProviderResilience r = resilience(50, 2, 50, 30000);
    AtomicInteger calls = new AtomicInteger();

    Integer slow = r.execute("omni", () -> {
      calls.incrementAndGet();
      try {
        Thread.sleep(500);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      return 99;
    });

    // Timeout de 50 ms: la llamada se corta antes de 500 ms.
    assertThat(slow).isNull();
    assertThat(calls).hasValue(1);
  }

  @Test
  void oneProviderBreakerDoesNotAffectAnother() {
    ModerationProviderResilience r = resilience(300, 1, 50, 30000);

    r.execute("omni", () -> {
      throw new RuntimeException("omni down");
    });
    assertThat(r.isAvailable("omni")).isFalse();
    assertThat(r.isAvailable("llama_guard")).isTrue();
    assertThat(r.execute("llama_guard", () -> "ok")).isEqualTo("ok");
  }

  @Test
  void breakerRecoversToHalfOpenAfterWait() throws InterruptedException {
    ModerationProviderResilience r = resilience(300, 1, 50, 100);

    r.execute("omni", () -> {
      throw new RuntimeException("down");
    });
    assertThat(r.isAvailable("omni")).isFalse();

    Thread.sleep(150); // supera open-wait-ms = 100
    assertThat(r.stateOf("omni")).isEqualTo(CircuitBreaker.State.HALF_OPEN);
    assertThat(r.execute("omni", () -> "ok")).isEqualTo("ok");
  }

  @Test
  void registersBreakerStateMetric() {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    ModerationProviderResilience r = new ModerationProviderResilience(300, 5, 50, 30000, registry);

    r.execute("omni", () -> "ok");

    var meter = registry.find("llm.moderation.breaker.state").gauge();
    assertThat(meter).isNotNull();
    assertThat(meter.value()).isEqualTo(0.0); // CLOSED => stateRank 0
  }

  @Test
  void worksWithoutMeterRegistry() {
    ModerationProviderResilience r = new ModerationProviderResilience(300, 5, 50, 30000, null);
    assertThat(r.execute("omni", () -> "ok")).isEqualTo("ok");
    assertThat(r.stateOf("omni")).isEqualTo(CircuitBreaker.State.CLOSED);
  }

  @Test
  void reportsStateOfNeverOpenedProviderAsClosed() {
    ModerationProviderResilience r = resilience(300, 5, 50, 30000);
    assertThat(r.stateOf("omni")).isEqualTo(CircuitBreaker.State.CLOSED);
    assertThat(r.stateOf("omni")).isEqualTo(CircuitBreaker.State.CLOSED);
  }

  @Test
  void handlesForcedOpenStateInMetricsRanking() throws Exception {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    ModerationProviderResilience r = new ModerationProviderResilience(300, 5, 50, 30000, registry);
    r.execute("omni", () -> "ok");

    // Fuerza el breaker a FORCED_OPEN para cubrir el default del ranking del gauge.
    java.lang.reflect.Field field = ModerationProviderResilience.class.getDeclaredField("breakers");
    field.setAccessible(true);
    java.util.Map<?, CircuitBreaker> map = (java.util.Map<?, CircuitBreaker>) field.get(r);
    CircuitBreaker cb = map.get("omni");
    cb.transitionToForcedOpenState();

    var meter = registry.find("llm.moderation.breaker.state").gauge();
    assertThat(meter).isNotNull();
    assertThat(meter.value()).isGreaterThan(0.0); // FORCED_OPEN => default del stateRank
  }

  @Test
  void breakerWrappedClassifierThrowsWhenExecuteReturnsNull() {
    ModerationProviderResilience r = resilience(300, 1, 50, 30000);
    // Abre el breaker con una falla.
    r.execute("omni", () -> {
      throw new RuntimeException("boom");
    });

    BreakerWrappedClassifier wrapped = new BreakerWrappedClassifier("omni",
        request -> ClassificationResult.allow("omni"), r);

    // Con el breaker abierto execute devuelve null y el wrapper lanza (el router hace failover).
    org.junit.jupiter.api.Assertions.assertThrows(
        IllegalStateException.class,
        () -> wrapped.classify(org.mockito.Mockito.mock(ClassificationRequest.class)));
  }

  @Test
  void breakerWrappedClassifierDelegatesOnSuccess() {
    ModerationProviderResilience r = resilience(300, 5, 50, 30000);
    BreakerWrappedClassifier wrapped = new BreakerWrappedClassifier("omni",
        request -> ClassificationResult.allow("omni"), r);

    ClassificationRequest req = org.mockito.Mockito.mock(ClassificationRequest.class);
    assertThat(wrapped.classify(req)).isNotNull();
  }

  /** H05-05: a provider with its own timeout (the safeguard, 500 ms) is not cut by the general 300 ms one. */
  @Test
  void aProviderTimeoutOverridesTheGeneralOneAndNullKeepsTheGeneral() {
    ModerationProviderResilience r = resilience(50, 5, 50, 30000);

    assertThat(r.execute("llama-guard", java.time.Duration.ofMillis(2000), () -> {
      sleep(150);
      return 1;
    })).isEqualTo(1);
    assertThat(r.execute("omni", null, () -> {
      sleep(500);
      return 2;
    })).isNull();
  }

  @Test
  void theWrappedClassifierUsesItsOwnTimeout() {
    ModerationProviderResilience r = resilience(50, 5, 50, 30000);
    BreakerWrappedClassifier wrapped = new BreakerWrappedClassifier("llama-guard", request -> {
      sleep(150);
      return ClassificationResult.allow("llama-guard");
    }, r, java.time.Duration.ofMillis(2000));

    assertThat(wrapped.classify(org.mockito.Mockito.mock(ClassificationRequest.class)).provider())
        .isEqualTo("llama-guard");
  }

  /** Must fail if shutdown does not close the executor: the call would still run and return 42. */
  @Test
  void afterShutdownNoCallRunsAndTheProviderDegrades() {
    ModerationProviderResilience r = resilience(300, 5, 50, 30000);
    AtomicInteger runs = new AtomicInteger();

    r.shutdown();
    Integer result = r.execute("omni", () -> {
      runs.incrementAndGet();
      return 42;
    });

    assertThat(result).isNull();
    assertThat(runs).hasValue(0);
  }
}