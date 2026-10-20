package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.ConnectionResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

class ConnectionTestResultsTest {
  /** Reloj que el test adelanta a mano. */
  private static final class MovableClock extends Clock {
    private Instant now = Instant.parse("2026-10-19T12:00:00Z");

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  private final MovableClock clock = new MovableClock();

  private final AtomicInteger calls = new AtomicInteger();

  private ConnectionResult probe() {
    return new ConnectionResult(calls.incrementAndGet(), List.of());
  }

  @Test
  void aSavedCredentialCallsTheProviderOncePerMinute() {
    var results = new ConnectionTestResults(clock);
    UUID groq = UUID.randomUUID();
    UUID gemini = UUID.randomUUID();

    for (int i = 0; i < 20; i++) {
      assertThat(results.cached(groq, this::probe).latencyMs()).isEqualTo(1);
    }
    results.cached(gemini, this::probe);
    assertThat(calls).hasValue(2);

    clock.advance(Duration.ofSeconds(59));
    results.cached(groq, this::probe);
    assertThat(calls).hasValue(2);

    clock.advance(Duration.ofSeconds(1));
    assertThat(results.cached(groq, this::probe).latencyMs()).isEqualTo(3);
  }

  @Test
  void invalidatingForcesANewProbe() {
    var results = new ConnectionTestResults(clock);
    UUID id = UUID.randomUUID();
    results.cached(id, this::probe);

    results.invalidate(id);

    assertThat(results.cached(id, this::probe).latencyMs()).isEqualTo(2);
  }

  @Test
  void aRejectionIsAlsoRememberedForAMinute() {
    var results = new ConnectionTestResults(clock);
    UUID revoked = UUID.randomUUID();
    Supplier<ConnectionResult> rejected = () -> {
      calls.incrementAndGet();
      throw new ProviderException("PROVIDER_AUTHENTICATION_FAILED", "key revocada");
    };

    for (int i = 0; i < 5; i++) {
      assertThatThrownBy(() -> results.cached(revoked, rejected)).isInstanceOf(ProviderException.class);
    }
    assertThat(calls).hasValue(1);

    clock.advance(ConnectionTestResults.TTL);
    assertThat(results.cached(revoked, this::probe).latencyMs()).isEqualTo(2);
  }

  @Test
  void aPassingFailureIsRememberedOnlyForAFewSeconds() {
    var results = new ConnectionTestResults(clock);
    UUID flaky = UUID.randomUUID();
    Supplier<ConnectionResult> timeout = () -> {
      calls.incrementAndGet();
      throw new ProviderException("TIMEOUT", "sin respuesta", null, ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    };

    for (int i = 0; i < 5; i++) {
      assertThatThrownBy(() -> results.cached(flaky, timeout)).isInstanceOf(ProviderException.class);
    }
    assertThat(calls).hasValue(1);

    clock.advance(ConnectionTestResults.TRANSIENT_TTL);
    assertThat(results.cached(flaky, this::probe).latencyMs()).isEqualTo(2);
  }

  @Test
  void anErrorOutsideTheProviderIsNotRememberedEither() {
    var results = new ConnectionTestResults(clock);
    UUID id = UUID.randomUUID();

    assertThatThrownBy(() -> results.cached(id, () -> {
      throw new IllegalArgumentException("configuración inválida");
    })).isInstanceOf(IllegalArgumentException.class);

    assertThat(results.cached(id, this::probe).latencyMs()).isEqualTo(1);
  }

  @Test
  void onlyRejectionsThatRepeatAreDefinitive() {
    assertThat(ConnectionTestResults.definitive(new ProviderException("PROVIDER_HTTP_401", "x"))).isTrue();
    assertThat(ConnectionTestResults.definitive(new ProviderException("INVALID_CREDENTIAL", "x"))).isTrue();
    assertThat(ConnectionTestResults.definitive(new ProviderException("PROVIDER_HTTP_429", "x"))).isFalse();
    assertThat(ConnectionTestResults.definitive(new ProviderException("PROVIDER_HTTP_503", "x"))).isFalse();
    assertThat(ConnectionTestResults.definitive(new ProviderException("SECRET_STORE_UNAVAILABLE", "x"))).isFalse();
    assertThat(ConnectionTestResults.definitive(new ProviderException(null, "x"))).isFalse();
    assertThat(ConnectionTestResults.definitive(new ProviderException("X", "x", null,
        ProviderFailure.of(ProviderFailureCategory.ACCESS_DENIED)))).isTrue();
    assertThat(ConnectionTestResults.definitive(new ProviderException("PROVIDER_HTTP_401", "x", null,
        ProviderFailure.of(ProviderFailureCategory.CAPACITY_LIMITED)))).isFalse();
  }

  @Test
  void aSlowProbeOfOneCredentialNeitherBlocksAnotherNorRunsTwice() throws Exception {
    var results = new ConnectionTestResults(clock);
    UUID slow = UUID.randomUUID();
    var started = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    Supplier<ConnectionResult> waiting = () -> {
      started.countDown();
      try {
        release.await(5, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      return probe();
    };

    var first = CompletableFuture.supplyAsync(() -> results.cached(slow, waiting));
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    var second = CompletableFuture.supplyAsync(() -> results.cached(slow, waiting));

    assertThat(results.cached(UUID.randomUUID(), this::probe).latencyMs()).isEqualTo(1);
    release.countDown();

    assertThat(first.get(5, TimeUnit.SECONDS).latencyMs()).isEqualTo(2);
    assertThat(second.get(5, TimeUnit.SECONDS).latencyMs()).isEqualTo(2);
    assertThat(calls).hasValue(2);
  }

  @Test
  void anErrorReleasesThoseWaitingAndLeavesNothingCached() throws Exception {
    var results = new ConnectionTestResults(clock);
    UUID broken = UUID.randomUUID();
    var started = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    Supplier<ConnectionResult> crashing = () -> {
      started.countDown();
      try {
        release.await(5, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      throw new AssertionError("se rompió");
    };

    var first = CompletableFuture.runAsync(() -> results.cached(broken, crashing));
    assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
    var waitingFailure = new AtomicReference<Throwable>();
    var waiting = new Thread(() -> {
      try {
        results.cached(broken, crashing);
      } catch (RuntimeException e) {
        waitingFailure.set(e);
      }
    });
    waiting.start();
    // Libera la prueba recién cuando el segundo hilo está bloqueado esperándola.
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
    while (waiting.getState() != Thread.State.WAITING && System.nanoTime() < deadline) {
      Thread.onSpinWait();
    }
    assertThat(waiting.getState()).isEqualTo(Thread.State.WAITING);
    release.countDown();

    assertThatThrownBy(() -> first.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(AssertionError.class);
    waiting.join(TimeUnit.SECONDS.toMillis(5));
    assertThat(waiting.isAlive()).isFalse();
    assertThat(waitingFailure.get()).isInstanceOf(IllegalStateException.class);
    assertThat(results.cached(broken, this::probe).latencyMs()).isEqualTo(1);
  }

  @Test
  void expiredResultsAreEvictedOnTheNextTest() {
    var results = new ConnectionTestResults(clock);
    UUID old = UUID.randomUUID();
    UUID flaky = UUID.randomUUID();
    results.cached(old, this::probe);
    assertThatThrownBy(() -> results.cached(flaky, () -> {
      throw new ProviderException("TIMEOUT", "sin respuesta", null, ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    })).isInstanceOf(ProviderException.class);
    assertThat(results.size()).isEqualTo(2);

    clock.advance(ConnectionTestResults.TRANSIENT_TTL);
    results.cached(UUID.randomUUID(), this::probe);
    assertThat(results.size()).isEqualTo(2);

    clock.advance(ConnectionTestResults.TTL);
    results.cached(UUID.randomUUID(), this::probe);
    assertThat(results.size()).isEqualTo(1);
  }
}
