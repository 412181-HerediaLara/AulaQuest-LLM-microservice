package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** La key personal solo cae al sistema cuando la llamada no generó; un timeout o
 * un resultado incierto se propagan para no duplicar la inferencia. */
class PersonalKeyAttemptTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final AiCallAttribution ATTRIBUTION =
      new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT);

  private final PersonalKeyRouting routing = mock(PersonalKeyRouting.class);
  private final PersonalKeyAttempt attempt = new PersonalKeyAttempt(routing);

  @Test
  void withoutAnActivationTheFunctionOnlyUsesTheSystem() {
    assertThat(PersonalKeyAttempt.NONE.attempt(PersonalKeyUse.MODERATOR, candidate -> "personal")).isEmpty();
    assertThat(withinScope(() -> attempt.attempt(PersonalKeyUse.MODERATOR, candidate -> "personal"))).isEmpty();
  }

  @Test
  void thePersonalKeyAnswersAndTheSystemIsNotUsed() {
    givenActivation();

    var seen = new AtomicReference<ModelCandidate>();
    var result = withinScope(() -> attempt.attempt(PersonalKeyUse.MODERATOR, candidate -> {
      seen.set(candidate);
      return "personal";
    }));

    assertThat(result).contains("personal");
    assertThat(seen.get().credentialId()).isEqualTo(CREDENTIAL);
  }

  @Test
  void aFailureThatDidNotGenerateFallsBackToTheSystem() {
    givenActivation();

    var result = withinScope(() -> attempt.attempt(PersonalKeyUse.MODERATOR, candidate -> {
      throw new ProviderException("PROVIDER_HTTP_500", "rechazada", null, ProviderFailure.http(500));
    }));

    assertThat(result).isEmpty();
  }

  @Test
  void aTimeoutIsNotRetriedWithTheSystemKey() {
    givenActivation();

    assertThatThrownBy(() -> withinScope(() -> attempt.attempt(PersonalKeyUse.MODERATOR, candidate -> {
      throw new ModelTimeoutException("timeout");
    }))).isInstanceOf(ModelTimeoutException.class);
  }

  @Test
  void anUnknownOutcomeIsNotRetriedWithTheSystemKey() {
    givenActivation();

    assertThatThrownBy(() -> withinScope(() -> attempt.attempt(PersonalKeyUse.MODERATOR, candidate -> {
      throw new InferenceOutcomeUnknownException("pudo facturarse");
    }))).isInstanceOf(InferenceOutcomeUnknownException.class);
  }

  @Test
  void aKeyThatIsNotAdmittedIsNotMaskedByTheSystem() {
    givenActivation();

    assertThatThrownBy(() -> withinScope(() -> attempt.attempt(PersonalKeyUse.AGENT, candidate -> {
      throw new PersonalKeyNotAllowedException(ModelFunction.AGENT);
    }))).isInstanceOf(PersonalKeyNotAllowedException.class);
  }

  private void givenActivation() {
    for (PersonalKeyUse use : PersonalKeyUse.values()) {
      when(routing.resolve(eq(use), any())).thenReturn(Optional.of(candidate()));
    }
  }

  private static <T> T withinScope(java.util.function.Supplier<T> body) {
    return AiCallScope.with(ATTRIBUTION, body);
  }

  private static ModelCandidate candidate() {
    return new ModelCandidate(0,
        new ModelDeploymentSummary(UUID.randomUUID(), "fake", "teacher-model", "1", "ENABLED"), CREDENTIAL);
  }
}
