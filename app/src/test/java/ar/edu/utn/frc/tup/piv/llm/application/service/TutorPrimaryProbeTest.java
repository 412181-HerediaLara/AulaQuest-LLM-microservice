package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class TutorPrimaryProbeTest {
  private final GatewayExecutor executor = mock(GatewayExecutor.class);
  private final List<Runnable> queued = new ArrayList<>();
  private final TutorPrimaryProbe probe = new TutorPrimaryProbe(executor, deployment -> null, queued::add);

  @Test
  void onlyAHalfOpenBreakerIsRecovering() {
    when(executor.breakerState("a")).thenReturn(Optional.of(CircuitBreaker.State.HALF_OPEN));
    when(executor.breakerState("b")).thenReturn(Optional.of(CircuitBreaker.State.OPEN));
    when(executor.breakerState("c")).thenReturn(Optional.empty());

    assertThat(probe.recovering("a")).isTrue();
    assertThat(probe.recovering("b")).isFalse();
    assertThat(probe.recovering("c")).isFalse();
  }

  @Test
  void runsOneProbeAtATimePerProviderAsPlatformCall() {
    var calls = new AtomicInteger();
    var attribution = new AtomicReference<AiCallAttribution>();
    Runnable check = () -> {
      calls.incrementAndGet();
      attribution.set(AiCallScope.current());
    };

    probe.start("a", "model-a", check);
    probe.start("a", "model-a", check);
    probe.start("b", "model-b", check);
    assertThat(queued).hasSize(2);

    queued.forEach(Runnable::run);
    assertThat(calls).hasValue(2);
    assertThat(attribution.get()).isEqualTo(TutorPrimaryProbe.ATTRIBUTION);

    probe.start("a", "model-a", check);
    assertThat(queued).hasSize(3);
  }

  @Test
  void aFailedProbeFreesTheProviderForTheNextOne() {
    probe.start("a", "model-a", () -> {
      throw new ModelTimeoutException("lento");
    });
    queued.getFirst().run();

    probe.start("a", "model-a", () -> { });
    assertThat(queued).hasSize(2);
  }

  @Test
  void aProbeThatCannotStartDoesNotBlockTheNextOne() {
    var accepted = new ArrayList<Runnable>();
    var refuseFirst = new AtomicInteger();
    var flaky = new TutorPrimaryProbe(executor, deployment -> null, command -> {
      if (refuseFirst.getAndIncrement() == 0) {
        throw new RejectedExecutionException("lleno");
      }
      accepted.add(command);
    });

    flaky.start("a", "model-a", () -> { });
    flaky.start("a", "model-a", () -> { });
    assertThat(accepted).hasSize(1);
  }

  @Test
  void requiresTheGatewayAndARunner() {
    assertThatThrownBy(() -> new TutorPrimaryProbe(null, deployment -> null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new TutorPrimaryProbe(executor, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new TutorPrimaryProbe(executor, deployment -> null, null))
        .isInstanceOf(NullPointerException.class);
    assertThat(new TutorPrimaryProbe(executor, deployment -> null)).isNotNull();
  }
}
