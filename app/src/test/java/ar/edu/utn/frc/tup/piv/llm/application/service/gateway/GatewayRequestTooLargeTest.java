package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** A provider size rejection is deterministic: one attempt, its own outcome, no breaker failure. */
class GatewayRequestTooLargeTest {
  @Test
  void aTooLargeRejectionIsNeverRetriedAndDoesNotCountAgainstTheBreaker() {
    var usage = new GatewayUsageLog();
    var executor = new GatewayExecutor(new GatewayProperties(), new GatewayBudget(), usage);
    var breaker = ((ProviderBreakers) ReflectionTestUtils.getField(executor, "breakers")).of("synthetic");
    var calls = new AtomicInteger();
    // The redacted shape the invocation gateway rethrows: a legacy code that is not
    // PROVIDER_HTTP_4xx, so only the normalized category can stop the retries.
    var rejected = new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null, ProviderFailure.http(413),
        "type=tokens; code=rate_limit_exceeded");
    var spec = new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.EVALUATOR, "synthetic", "model"),
        new GatewayExecutor.Execution<>(8188, Duration.ofSeconds(2), new GatewayExecutor.Callbacks<String>(() -> {
          calls.incrementAndGet();
          throw rejected;
        }, null, ignored -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, true));

    assertThatThrownBy(() -> executor.run(spec)).isInstanceOf(ModelUnavailableException.class)
        .hasMessage("failure").hasRootCause(rejected);

    assertThat(calls).hasValue(1);
    assertThat(usage.recent(1)).singleElement().satisfies(call -> {
      assertThat(call.outcome()).isEqualTo(GatewayUsageLog.Outcome.REQUEST_TOO_LARGE);
      assertThat(call.inputTokens()).isEqualTo(8188);
      assertThat(call.attempts()).isEqualTo(1);
    });
    assertThat(breaker.getMetrics().getNumberOfFailedCalls()).isZero();
  }

  @Test
  void onlyTheTooLargeCategoryChangesTheFailureOutcome() {
    var tooLarge = new ProviderException("X", "safe", null, ProviderFailure.http(413));
    assertThat(GatewayCallFailure.failureOutcome(new IllegalStateException(tooLarge)))
        .isEqualTo(GatewayUsageLog.Outcome.REQUEST_TOO_LARGE);
    assertThat(GatewayCallFailure.failureOutcome(new ProviderException("X", "safe", null, ProviderFailure.http(400))))
        .isEqualTo(GatewayUsageLog.Outcome.PROVIDER_ERROR);
    assertThat(GatewayCallFailure.isRequestTooLarge(new IllegalStateException(tooLarge))).isTrue();
    assertThat(GatewayCallFailure.isRequestTooLarge(
        new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null, ProviderFailure.http(503)))).isFalse();
  }
}
