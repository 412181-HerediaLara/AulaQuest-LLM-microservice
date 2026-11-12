package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayTargetRevision;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorOperation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import java.time.Duration;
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
import org.slf4j.MDC;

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
  void theProbeCarriesTheTraceOfTheTurnThatStartedItAndLeavesNoneBehind() {
    var seen = new AtomicReference<String>();
    MDC.put("requestId", "req-1");
    probe.start("a", "model-a", () -> seen.set(MDC.get("requestId")));
    MDC.clear();

    queued.getFirst().run();

    assertThat(seen).hasValue("req-1");
    assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();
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
  void aProbeDoesNotReserveTimeForAnotherCandidate() {
    Duration timeout = Duration.ofSeconds(6);
    var operation = new TutorOperation(timeout, 2, 2, Duration.ofSeconds(2), System::nanoTime);
    when(executor.startTutorOperation(timeout)).thenReturn(operation);
    var candidate = candidate("provider-a", "model-a");
    var check = new TutorPrimaryProbe.Check(mock(RoutingObservability.class), timeout,
        (prompts, actualOperation, observation) -> {
          actualOperation.startAttempt(timeout);
          assertThat(actualOperation.attemptCutByReserve()).isFalse();
        });

    probe.start(candidate, check);
    queued.getFirst().run();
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
  void theBreakerKeyCarriesTheKeyRevisionOfTheRealCall() {
    UUID key = UUID.randomUUID();
    var withKey = new TutorPrimaryProbe(executor, deployment -> key, queued::add);
    var revisions = mock(GatewayTargetRevision.class);
    when(revisions.withRevision(any())).thenAnswer(call -> {
      GatewayExecutor.Target target = call.getArgument(0);
      return new GatewayExecutor.Target(target.function(), target.provider(), target.model(),
          target.credentialId(), "rev-1");
    });
    var principal = candidate("provider-a", "model-a");
    var backup = candidate("provider-b", "model-b");
    String revisioned = new GatewayExecutor.Target(ModelFunction.TUTOR, "provider-a", "model-a", key,
        "rev-1").breakerKey();
    when(executor.breakerState(revisioned)).thenReturn(Optional.of(CircuitBreaker.State.HALF_OPEN));

    assertThat(withKey.replaces(ModelFunction.TUTOR, List.of(principal, backup), 0, candidate -> true)).isFalse();
    withKey.useRevisions(revisions);
    assertThat(withKey.replaces(ModelFunction.TUTOR, List.of(principal, backup), 0, candidate -> true)).isTrue();
  }

  @Test
  void theCodeAgentHasItsOwnBreakerKeyApartFromTheTutor() {
    UUID key = UUID.randomUUID();
    var withKey = new TutorPrimaryProbe(executor, deployment -> key, queued::add);
    var principal = candidate("provider-a", "model-a");
    var backup = candidate("provider-b", "model-b");
    String codeAgentKey = new GatewayExecutor.Target(ModelFunction.CODE_AGENT, "provider-a", "model-a", key)
        .breakerKey();
    when(executor.breakerState(codeAgentKey)).thenReturn(Optional.of(CircuitBreaker.State.HALF_OPEN));

    assertThat(codeAgentKey).endsWith("|code_agent");
    assertThat(withKey.replaces(ModelFunction.CODE_AGENT, List.of(principal, backup), 0, candidate -> true)).isTrue();
    assertThat(withKey.replaces(ModelFunction.TUTOR, List.of(principal, backup), 0, candidate -> true)).isFalse();
  }

  private static ModelCandidate candidate(String provider, String model) {
    return new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), provider, model, "1", "ENABLED"), UUID.randomUUID());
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
