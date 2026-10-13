package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class GatewayFailureSignalTest {
  @ParameterizedTest
  @MethodSource("gatewaySignals")
  void recognizesNestedGatewaySignalsWithoutReadingTheirMessages(Throwable cause, Signal expected) {
    var facts = GatewayFailureSignal.from(new RuntimeException("private", cause));
    assertThat(facts.signal()).isEqualTo(expected);
    assertThat(facts.failure()).isEqualTo(ProviderFailure.UNKNOWN);
  }

  static Stream<Arguments> gatewaySignals() {
    return Stream.of(
        Arguments.of(new InterruptedException(), Signal.CANCELLED),
        Arguments.of(new CancellationException(), Signal.CANCELLED),
        Arguments.of(new BudgetExceededException(ModelFunction.TUTOR, "private"), Signal.BUDGET_EXHAUSTED),
        Arguments.of(new InvalidModelResponseException("private"), Signal.INVALID_RESPONSE),
        Arguments.of(new ProviderUnavailableException("private"), Signal.BREAKER_REJECTED),
        Arguments.of(new ModelTimeoutException("private"), Signal.ATTEMPT_TIMEOUT),
        Arguments.of(new InvocationDeadlineExceededException(), Signal.DEADLINE_EXHAUSTED),
        Arguments.of(new TimeoutException(), Signal.ATTEMPT_TIMEOUT));
  }

  @Test
  void retainsOnlyStructuredMetadataFromANestedProviderException() {
    var failure = new ProviderException("legacy", "private", null, ProviderFailure.http(429));
    var facts = GatewayFailureSignal.from(new RuntimeException("private", new RuntimeException(failure)));
    assertThat(facts).isEqualTo(new GatewayFailureSignal(Signal.PROVIDER, ProviderFailure.http(429)));
    assertThat(facts.toString()).doesNotContain("private", "legacy");
  }

  @Test
  void gatewayStopSignalsTakePrecedenceOverProviderMetadata() {
    var original = new ProviderException("legacy", "private", new InterruptedException(), ProviderFailure.http(503));
    assertThat(GatewayFailureSignal.from(original).signal()).isEqualTo(Signal.CANCELLED);
  }

  @Test
  void doesNotGuessFromLegacyCodesMessagesOrInnerProviderExceptions() {
    var legacy = new ProviderException("PROVIDER_HTTP_429", "HTTP 503", null);
    assertThat(GatewayFailureSignal.from(legacy).failure()).isEqualTo(ProviderFailure.UNKNOWN);
    var normalized = new ProviderException("code", "private", null, ProviderFailure.http(503));
    var outerUnknown = new ProviderException("legacy", "private", normalized);
    assertThat(GatewayFailureSignal.from(outerUnknown).failure()).isEqualTo(ProviderFailure.UNKNOWN);
  }

  @Test
  void unknownNullAndCyclicCausesTerminateSafely() {
    var first = new RuntimeException("429 quota exhausted");
    var second = new RuntimeException("timeout 503");
    first.initCause(second);
    second.initCause(first);
    assertThat(GatewayFailureSignal.from(first).failure()).isEqualTo(ProviderFailure.UNKNOWN);
    assertThat(GatewayFailureSignal.from(null).failure()).isEqualTo(ProviderFailure.UNKNOWN);
    var unreadable = new RuntimeException() {
      @Override
      public String getMessage() {
        throw new AssertionError("must not read messages");
      }
    };
    assertThat(GatewayFailureSignal.from(unreadable).failure()).isEqualTo(ProviderFailure.UNKNOWN);
  }

  @Test
  void rejectsMissingSafeFacts() {
    assertThatNullPointerException().isThrownBy(() -> new GatewayFailureSignal(null, ProviderFailure.UNKNOWN));
    assertThatNullPointerException().isThrownBy(() -> new GatewayFailureSignal(Signal.PROVIDER, null));
  }
}
