package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Access;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Availability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.NextConstraint;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class InvocationFailurePolicyTest {
  private final InvocationFailurePolicy policy = new InvocationFailurePolicy();
  private final Access principal = new Access("gemini", UUID.randomUUID());
  private final Access backup = new Access("anthropic", UUID.randomUUID());

  @ParameterizedTest
  @CsvSource({
      "INVALID_REQUEST, STOP, IGNORE", "INVALID_CONFIGURATION, NEXT_CANDIDATE, IGNORE",
      "ACCESS_DENIED, NEXT_CANDIDATE, IGNORE", "RESOURCE_NOT_FOUND, NEXT_CANDIDATE, IGNORE",
      "CAPACITY_LIMITED, NEXT_CANDIDATE, IGNORE", "TIMEOUT, NEXT_CANDIDATE, FAILURE",
      "TRANSPORT_FAILURE, NEXT_CANDIDATE, FAILURE", "PROVIDER_FAILURE, NEXT_CANDIDATE, FAILURE",
      "UNKNOWN, STOP, IGNORE", "REQUEST_TOO_LARGE, NEXT_CANDIDATE, IGNORE"
  })
  void appliesEveryCategoryWithoutGatewayRetry(
      ProviderFailureCategory category, Action action, Availability availability) {
    var result = policy.decide(ModelFunction.TUTOR, Signal.PROVIDER, ProviderFailure.of(category));
    assertThat(result.action()).isEqualTo(action).isNotEqualTo(Action.RETRY_SAME);
    assertThat(result.availability()).isEqualTo(availability);
    assertThat(result.allowsNext(principal, backup, true)).isEqualTo(action == Action.NEXT_CANDIDATE);
    assertThat(result.allowsNext(principal, backup, false)).isFalse();
  }

  @ParameterizedTest
  @CsvSource({
      "ATTEMPT_TIMEOUT, NEXT_CANDIDATE, FAILURE", "BREAKER_REJECTED, NEXT_CANDIDATE, IGNORE",
      "INVALID_RESPONSE, STOP, RESPONDED", "BUDGET_EXHAUSTED, STOP, IGNORE",
      "DEADLINE_EXHAUSTED, STOP, IGNORE", "CANCELLED, STOP, IGNORE",
      "FUNCTION_UNAVAILABLE, STOP, IGNORE", "GUARDRAIL, STOP, IGNORE"
  })
  void separatesGatewaySignalsFromProviderCategories(Signal signal, Action action, Availability availability) {
    var result = policy.decide(ModelFunction.TUTOR, signal, ProviderFailure.UNKNOWN);
    assertThat(result.action()).isEqualTo(action);
    assertThat(result.availability()).isEqualTo(availability);
  }

  @ParameterizedTest
  @EnumSource(value = ModelFunction.class, names = {"TUTOR", "CODE_AGENT"}, mode = EnumSource.Mode.EXCLUDE)
  void doesNotEnableTheNewMatrixForOtherFunctions(ModelFunction function) {
    var result = policy.decide(function, Signal.PROVIDER, ProviderFailure.http(503));
    assertThat(result.action()).isEqualTo(Action.STOP);
    assertThat(result.allowsNext(principal, backup, true)).isFalse();
  }

  @Test
  void accessDeniedRequiresBothAnIndependentProviderAndCredentialReference() {
    var result = policy.decide(ModelFunction.TUTOR, Signal.PROVIDER, ProviderFailure.http(403));
    assertThat(result.nextConstraint()).isEqualTo(NextConstraint.INDEPENDENT_ACCESS);
    assertThat(result.allowsNext(principal, backup, true)).isTrue();
    assertThat(result.allowsNext(principal, new Access("GEMINI", backup.credentialId()), true)).isFalse();
    assertThat(result.allowsNext(principal, new Access("anthropic", principal.credentialId()), true)).isFalse();
    assertThat(result.allowsNext(null, backup, true)).isFalse();
    assertThat(result.allowsNext(principal, null, true)).isFalse();
    assertThat(result.allowsNext(new Access(null, principal.credentialId()), backup, true)).isFalse();
    assertThat(result.allowsNext(new Access(" ", principal.credentialId()), backup, true)).isFalse();
    assertThat(result.allowsNext(principal, new Access(null, backup.credentialId()), true)).isFalse();
    assertThat(result.allowsNext(principal, new Access(" ", backup.credentialId()), true)).isFalse();
    assertThat(result.allowsNext(new Access("gemini", null), backup, true)).isFalse();
    assertThat(result.allowsNext(principal, new Access("anthropic", null), true)).isFalse();
  }

  @Test
  void budgetCannotBeEvadedWithAnotherProvider() {
    var result = policy.decide(ModelFunction.TUTOR, Signal.BUDGET_EXHAUSTED, ProviderFailure.http(429));
    assertThat(result.allowsNext(principal, backup, true)).isFalse();
  }

  @Test
  void categoryRatherThanHttpStatusDecidesThePolicy() {
    var result = policy.decide(ModelFunction.TUTOR, Signal.PROVIDER,
        new ProviderFailure(ProviderFailureCategory.UNKNOWN, 503));
    assertThat(result.action()).isEqualTo(Action.STOP);
  }

  @Test
  void rejectsMissingFactsInsteadOfInventingACategory() {
    assertThatNullPointerException().isThrownBy(() -> policy.decide(ModelFunction.TUTOR, null, ProviderFailure.UNKNOWN));
    assertThatNullPointerException().isThrownBy(() -> policy.decide(ModelFunction.TUTOR, Signal.PROVIDER, null));
    assertThat(policy.decide(null, Signal.PROVIDER, ProviderFailure.http(503)).action()).isEqualTo(Action.STOP);
  }

  @ParameterizedTest
  @EnumSource(Signal.class)
  void theCodeAgentDecidesExactlyLikeTheTutorForEverySignalAndCategory(Signal signal) {
    for (ProviderFailureCategory category : ProviderFailureCategory.values()) {
      var failure = ProviderFailure.of(category);
      var tutor = policy.decide(ModelFunction.TUTOR, signal, failure);
      var code = policy.decide(ModelFunction.CODE_AGENT, signal, failure);
      assertThat(code).isEqualTo(tutor);
    }
  }
}
