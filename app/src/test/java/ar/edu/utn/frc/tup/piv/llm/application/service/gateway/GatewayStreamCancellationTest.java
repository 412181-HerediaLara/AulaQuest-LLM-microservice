package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.FailureObservation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Availability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** A client Stop is neutral for the breaker, the fallback and the provider-error accounting;
 * an exceeded deadline stays a failure. */
class GatewayStreamCancellationTest {
  private static final int PRESSES = 8;

  private final List<AiCallEntry> saved = new ArrayList<>();
  private final AiCallLogPort port = new AiCallLogPort() {
    @Override
    public void save(AiCallEntry entry) {
      saved.add(entry);
    }

    @Override
    public List<AiDailyUsage> successfulUsageSince(Instant since) {
      return List.of();
    }
  };
  private final GatewayExecutor executor = new GatewayExecutor(new GatewayProperties(), new GatewayBudget(),
      new GatewayUsageLog(null, new AiCallCostCalculator(new GatewayProperties(), null),
          AiCallLogWriter.synchronous(port), courseId -> java.util.Optional.of(true)));
  private final List<FailureObservation> observations = new ArrayList<>();

  private GatewayExecutor.Spec<String> spec(Supplier<String> call) {
    return new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.TUTOR, "synthetic", "model"),
        new GatewayExecutor.Execution<>(0, java.time.Duration.ofSeconds(2),
            new GatewayExecutor.Callbacks<>(call, null, ignored -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, false));
  }

  private io.github.resilience4j.circuitbreaker.CircuitBreaker breaker() {
    var breakers = (ProviderBreakers) ReflectionTestUtils.getField(executor, "breakers");
    return breakers.of("synthetic");
  }

  @Test
  void manyClientCancelsNeverOpenTheBreakerNorTriggerFallbackAndAreLoggedAsCancelled() {
    for (int press = 0; press < PRESSES; press++) {
      assertThatThrownBy(() -> executor.runTutor(spec(() -> {
        throw new StreamCancelledException();
      }), observations::add)).isInstanceOf(RuntimeException.class);
    }

    var breaker = breaker();
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
    assertThat(breaker.getState()).isEqualTo(io.github.resilience4j.circuitbreaker.CircuitBreaker.State.CLOSED);
    assertThat(observations).hasSize(PRESSES).allSatisfy(observation -> {
      assertThat(observation.facts().signal()).isEqualTo(Signal.CANCELLED);
      assertThat(observation.decision().action()).isEqualTo(Action.STOP);
      assertThat(observation.decision().availability()).isEqualTo(Availability.IGNORE);
    });
    assertThat(saved).hasSize(PRESSES).allSatisfy(entry ->
        assertThat(entry.measure().outcome()).isEqualTo("CANCELLED"));
  }

  @Test
  void anExceededDeadlineStaysAProviderFailure() {
    assertThatThrownBy(() -> executor.runTutor(spec(() -> {
      throw new InvocationDeadlineExceededException();
    }), observations::add)).isInstanceOf(RuntimeException.class);

    assertThat(breaker().getMetrics().getNumberOfFailedCalls()).isEqualTo(1);
    assertThat(observations).singleElement().satisfies(observation -> {
      assertThat(observation.decision().availability()).isEqualTo(Availability.FAILURE);
      assertThat(observation.facts().signal()).isEqualTo(Signal.DEADLINE_EXHAUSTED);
    });
    assertThat(saved).singleElement().satisfies(entry ->
        assertThat(entry.measure().outcome()).isNotEqualTo("CANCELLED"));
  }

  @Test
  void theCacheHitReachesTheCallLogOnTheRecordingThreadAndIsConsumedOnce() {
    CachedTokensScope.set(321);
    var log = new GatewayUsageLog(null, new AiCallCostCalculator(new GatewayProperties(), null),
        AiCallLogWriter.synchronous(port), courseId -> java.util.Optional.of(true));

    log.record(new GatewayUsageLog.CallOutcome(
        new GatewayUsageLog.CallIdentity(ModelFunction.TUTOR, "acme", "m1"),
        new GatewayUsageLog.CallMetrics(10L, GatewayUsageLog.Outcome.OK, 100, 5, 1)));
    log.record(new GatewayUsageLog.CallOutcome(
        new GatewayUsageLog.CallIdentity(ModelFunction.TUTOR, "acme", "m1"),
        new GatewayUsageLog.CallMetrics(10L, GatewayUsageLog.Outcome.OK, 100, 5, 1)));

    assertThat(saved).hasSize(2);
    assertThat(saved.get(0).measure().cachedTokens()).isEqualTo(321);
    assertThat(saved.get(1).measure().cachedTokens()).isNull();
  }
}
