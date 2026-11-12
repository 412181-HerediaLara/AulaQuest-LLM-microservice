package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort.TurnCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.PinnedModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.UsableKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.ChoiceRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.CredentialChoice;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** La regla de qué credencial usa un turno, sin base de datos: las siete condiciones, el turno fijo y las fallas. */
class StudentKeyRoutingTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final String THEN = "STUDENT_THEN_SYSTEM";
  private static final String ONLY = "STUDENT_ONLY";

  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final AssistantTurnCredentialPort turns = mock(AssistantTurnCredentialPort.class);
  private final StudentKeyRouting routing = new StudentKeyRouting(keys, policies, turns,
      Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(30));

  private static ChoiceRequest request(Assistance assistance, String attemptMode, String mode, String turn) {
    return new ChoiceRequest(ORGANIZATION, AiCallDomain.ASSISTANT, assistance, assistance.modelFunction(), STUDENT,
        COURSE, attemptMode, mode, turn);
  }

  private static ChoiceRequest practice(String mode) {
    return request(Assistance.ASSISTED, "PRACTICE", mode, "turn-1");
  }

  private void policy(String mode, PinnedModel... models) {
    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.of(
        new Policy(ORGANIZATION, COURSE, mode, "SYSTEM_ONLY", List.of(models), UUID.randomUUID(), NOW)));
  }

  private void usable(String provider, UUID credential) {
    when(keys.findUsable(any(), any(), anyCollection(), any())).thenAnswer(call -> {
      boolean asked = ((java.util.Collection<?>) call.getArgument(2)).contains(provider);
      return asked ? Optional.of(new UsableKey(UUID.randomUUID(), credential, provider, "openai-compatible"))
          : Optional.empty();
    });
  }

  private static PinnedModel pinned(String provider, String model) {
    return new PinnedModel(provider, DEPLOYMENT, model);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"ASSESSMENT", "EXAM", "practice", " PRACTICE", "OTHER"})
  void anAttemptThatIsNotExactlyPracticeNeverReadsNorWritesAnything(String attemptMode) {
    CredentialChoice choice = routing.choose(request(Assistance.AGENT, attemptMode, THEN, "turn-1"));

    assertThat(choice.scope()).isEqualTo(Scope.SYSTEM);
    verifyNoInteractions(keys, policies, turns);
  }

  @Test
  void theSocraticTutorAMissingTurnAndANonStudentModeNeverReadNorWriteAnything() {
    assertThat(routing.choose(request(Assistance.SOCRATIC_TUTOR, "PRACTICE", THEN, "t")).student()).isFalse();
    assertThat(routing.choose(request(Assistance.ASSISTED, "PRACTICE", THEN, null)).student()).isFalse();
    assertThat(routing.choose(request(Assistance.ASSISTED, "PRACTICE", THEN, " ")).student()).isFalse();
    assertThat(routing.choose(request(Assistance.ASSISTED, "PRACTICE", "SYSTEM_ONLY", "t")).student()).isFalse();
    assertThat(routing.choose(request(Assistance.ASSISTED, "PRACTICE", null, "t")).student()).isFalse();
    assertThat(routing.choose(new ChoiceRequest(ORGANIZATION, AiCallDomain.TUTOR, Assistance.ASSISTED,
        ModelFunction.CODE_AGENT, STUDENT, COURSE, "PRACTICE", THEN, "t")).student()).isFalse();
    verifyNoInteractions(keys, policies, turns);
  }

  @Test
  void aFirstStepWithAPolicyAndAKeyPinsTheStudentCredentialAndTheModelOfTheCourse() {
    policy(THEN, pinned("gemini", "gemini-pro"), pinned("openai", "gpt-x"));
    usable("openai", CREDENTIAL);
    when(turns.find(ORGANIZATION, STUDENT, "turn-1")).thenReturn(Optional.empty()).thenAnswer(call -> Optional.of(
        new TurnCredential(ORGANIZATION, "turn-1", STUDENT, COURSE, "STUDENT", CREDENTIAL, "openai", "gpt-x",
            DEPLOYMENT, NOW)));
    when(keys.ownsCredential(ORGANIZATION, STUDENT, CREDENTIAL)).thenReturn(true);

    CredentialChoice choice = routing.choose(practice(THEN));

    assertThat(choice).isEqualTo(new CredentialChoice(Scope.STUDENT, CREDENTIAL, "openai", "gpt-x", DEPLOYMENT, true));
    verify(turns).insertIfAbsent(any());
    verify(keys).findUsable(ORGANIZATION, STUDENT, List.of("gemini"), NOW.minus(Duration.ofMinutes(30)));
  }

  @Test
  void theLowestPositionWithAUsableKeyWins() {
    policy(THEN, pinned("gemini", "gemini-pro"), pinned("openai", "gpt-x"));
    when(keys.findUsable(any(), any(), anyCollection(), any())).thenAnswer(call -> Optional.of(
        new UsableKey(UUID.randomUUID(), CREDENTIAL, ((List<?>) call.getArgument(2)).getFirst().toString(), "x")));
    when(turns.find(any(), any(), any())).thenReturn(Optional.empty()).thenReturn(Optional.of(
        new TurnCredential(ORGANIZATION, "turn-1", STUDENT, COURSE, "STUDENT", CREDENTIAL, "gemini", "gemini-pro",
            DEPLOYMENT, NOW)));
    when(keys.ownsCredential(any(), any(), any())).thenReturn(true);

    assertThat(routing.choose(practice(THEN)).provider()).isEqualTo("gemini");
  }

  @Test
  void aTurnAlreadyFixedIsUsedAsIsEvenIfThePolicyDisappeared() {
    when(turns.find(ORGANIZATION, STUDENT, "turn-1")).thenReturn(Optional.of(
        new TurnCredential(ORGANIZATION, "turn-1", STUDENT, COURSE, "STUDENT", CREDENTIAL, "openai", "gpt-x",
            DEPLOYMENT, NOW)));
    when(keys.ownsCredential(ORGANIZATION, STUDENT, CREDENTIAL)).thenReturn(true);

    CredentialChoice choice = routing.choose(practice(ONLY));

    assertThat(choice.student()).isTrue();
    assertThat(choice.fallbackNextTurn()).isFalse();
    verifyNoInteractions(policies);
    verify(turns, never()).insertIfAbsent(any());
  }

  @Test
  void aFixedSystemTurnStaysOnTheSystemEvenIfAKeyAppeared() {
    when(turns.find(ORGANIZATION, STUDENT, "turn-1")).thenReturn(Optional.of(
        new TurnCredential(ORGANIZATION, "turn-1", STUDENT, COURSE, "SYSTEM", null, null, null, null, NOW)));

    assertThat(routing.choose(practice(THEN)).student()).isFalse();
    verifyNoInteractions(policies);
    verify(keys, never()).findUsable(any(), any(), anyCollection(), any());
  }

  @Test
  void aFixedStudentTurnWhoseKeyIsGoneAsksForTheKeyAndNeverSwitches() {
    when(turns.find(ORGANIZATION, STUDENT, "turn-1")).thenReturn(Optional.of(
        new TurnCredential(ORGANIZATION, "turn-1", STUDENT, COURSE, "STUDENT", CREDENTIAL, "openai", "gpt-x",
            DEPLOYMENT, NOW)));
    when(keys.ownsCredential(ORGANIZATION, STUDENT, CREDENTIAL)).thenReturn(false);

    assertThatThrownBy(() -> routing.choose(practice(THEN))).isInstanceOfSatisfying(StudentKeyException.class,
        failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_REQUIRED");
          assertThat(failure.fallbackNextTurn()).isTrue();
        });
  }

  @Test
  void withoutAUsableKeyTheMixedModeFallsToTheSystemAndFixesTheTurnThere() {
    policy(THEN, pinned("openai", "gpt-x"));
    when(keys.findUsable(any(), any(), anyCollection(), any())).thenReturn(Optional.empty());
    when(turns.find(any(), any(), any())).thenReturn(Optional.empty()).thenReturn(Optional.of(
        new TurnCredential(ORGANIZATION, "turn-1", STUDENT, COURSE, "SYSTEM", null, null, null, null, NOW)));

    assertThat(routing.choose(practice(THEN)).student()).isFalse();
    verify(turns).insertIfAbsent(any());
  }

  @Test
  void theStrictModeAsksForTheKeyWhenThereIsNoneOfAnyPinnedProvider() {
    policy(ONLY, pinned("openai", "gpt-x"));
    when(keys.findUsable(any(), any(), anyCollection(), any())).thenReturn(Optional.empty());
    when(keys.list(ORGANIZATION, STUDENT)).thenReturn(List.of());

    assertThatThrownBy(() -> routing.choose(practice(ONLY))).isInstanceOfSatisfying(StudentKeyException.class,
        failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_REQUIRED");
          assertThat(failure.fallbackNextTurn()).isFalse();
        });
    verify(turns, never()).insertIfAbsent(any());
  }

  @Test
  void theStrictModeReportsWhyTheStoredKeyDoesNotServe() {
    policy(ONLY, pinned("openai", "gpt-x"));
    when(keys.findUsable(any(), any(), anyCollection(), any())).thenReturn(Optional.empty());
    when(keys.list(ORGANIZATION, STUDENT)).thenReturn(List.of(stored("gemini", null),
        stored("openai", "STUDENT_KEY_QUOTA")));

    assertThatThrownBy(() -> routing.choose(practice(ONLY))).isInstanceOfSatisfying(StudentKeyException.class,
        failure -> assertThat(failure.reason()).isEqualTo("STUDENT_KEY_QUOTA"));
  }

  @Test
  void aProviderRejectionIsMarkedFailingAndAnOutageOnlyRecorded() {
    var choice = new CredentialChoice(Scope.STUDENT, CREDENTIAL, "openai", "gpt-x", DEPLOYMENT, true);

    var denied = routing.failed(choice, provider(ProviderFailureCategory.ACCESS_DENIED, 401));
    var limited = routing.failed(choice, provider(ProviderFailureCategory.CAPACITY_LIMITED, 429));
    var outage = routing.failed(choice, new IllegalStateException("timeout"));

    assertThat(denied.reason()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(limited.reason()).isEqualTo("STUDENT_KEY_QUOTA");
    assertThat(outage.reason()).isEqualTo("STUDENT_KEY_FAILED");
    assertThat(denied.fallbackNextTurn()).isTrue();
    verify(keys).markFailing(CREDENTIAL, "STUDENT_KEY_INVALID", NOW);
    verify(keys).markFailing(CREDENTIAL, "STUDENT_KEY_QUOTA", NOW);
    verify(keys).recordFailure(CREDENTIAL, "STUDENT_KEY_FAILED", NOW);
    verify(keys, never()).markFailing(CREDENTIAL, "STUDENT_KEY_FAILED", NOW);
  }

  @Test
  void aSuccessKeepsTheKeyActiveAndStampsItsUse() {
    routing.succeeded(new CredentialChoice(Scope.STUDENT, CREDENTIAL, "openai", "gpt-x", DEPLOYMENT, false));

    verify(keys).markActive(CREDENTIAL);
    verify(keys).touchLastUsed(CREDENTIAL, NOW);
  }

  private static ProviderException provider(ProviderFailureCategory category, int status) {
    return new ProviderException("PROVIDER_HTTP_" + status, "x", null, new ProviderFailure(category, status, false));
  }

  private static StoredKey stored(String provider, String reason) {
    return new StoredKey(UUID.randomUUID(), ORGANIZATION, STUDENT, provider, UUID.randomUUID(), "FAILING", reason,
        NOW, "byok-v1", NOW, NOW, null, null, "mask");
  }
}
