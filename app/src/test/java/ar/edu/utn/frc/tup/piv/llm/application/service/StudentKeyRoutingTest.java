package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.inOrder;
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
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** La regla de qué credencial usa un turno, sin base de datos: las siete condiciones, el turno fijo y las fallas. */
class StudentKeyRoutingTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ATTEMPT = UUID.randomUUID();
  private static final UUID CREDENTIAL = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final String THEN = "STUDENT_THEN_SYSTEM";
  private static final String ONLY = "STUDENT_ONLY";

  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final AssistantTurnCredentialPort turns = mock(AssistantTurnCredentialPort.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final StudentKeyRouting routing = new StudentKeyRouting(keys, policies, turns, models,
      Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMinutes(30));

  private static ChoiceRequest request(Assistance assistance, String attemptMode, String mode, String turn) {
    return new ChoiceRequest(ORGANIZATION, AiCallDomain.ASSISTANT, assistance, assistance.modelFunction(), STUDENT,
        ATTEMPT, COURSE, attemptMode, mode, turn);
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
  @ValueSource(strings = {" ", "ASSESSMENT", "EXAM", "practice", " PRACTICE", "OTHER"})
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
        ModelFunction.CODE_AGENT, STUDENT, ATTEMPT, COURSE, "PRACTICE", THEN, "t")).student()).isFalse();
    verifyNoInteractions(keys, policies, turns);
  }

  @Test
  void aFirstStepWithAPolicyAndAKeyPinsTheStudentCredentialAndTheModelOfTheCourse() {
    policy(THEN, pinned("gemini", "gemini-pro"), pinned("openai", "gpt-x"));
    usable("openai", CREDENTIAL);
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.empty()).thenAnswer(call -> Optional.of(
        studentRow("openai", "gpt-x", 1)));
    storedKey("openai", CREDENTIAL, 1);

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
    when(turns.find(any(), any(), any(), any())).thenReturn(Optional.empty()).thenReturn(Optional.of(
        studentRow("gemini", "gemini-pro", 1)));
    storedKey("gemini", CREDENTIAL, 1);

    assertThat(routing.choose(practice(THEN)).provider()).isEqualTo("gemini");
  }

  @Test
  void aTurnAlreadyFixedIsUsedAsIsEvenIfThePolicyDisappeared() {
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.of(
        studentRow("openai", "gpt-x", 1)));
    storedKey("openai", CREDENTIAL, 1);

    CredentialChoice choice = routing.choose(practice(ONLY));

    assertThat(choice.student()).isTrue();
    assertThat(choice.fallbackNextTurn()).isFalse();
    verifyNoInteractions(policies);
    verify(turns, never()).insertIfAbsent(any());
  }

  @Test
  void aFixedSystemTurnStaysOnTheSystemEvenIfAKeyAppeared() {
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.of(
        systemRow(null)));

    assertThat(routing.choose(practice(THEN)).student()).isFalse();
    verifyNoInteractions(policies);
    verify(keys, never()).findUsable(any(), any(), anyCollection(), any());
  }

  @Test
  void aFixedStudentTurnWhoseKeyIsGoneAsksForTheKeyAndNeverSwitches() {
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.of(
        studentRow("openai", "gpt-x", 1)));
    when(keys.find(ORGANIZATION, STUDENT, "openai")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> routing.choose(practice(THEN))).isInstanceOfSatisfying(StudentKeyException.class,
        failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_CHANGED");
          assertThat(failure.fallbackNextTurn()).isTrue();
        });
  }

  @Test
  void aKeyRotatedBetweenTwoStepsOfTheTurnFailsWithChangedAndNeverSwitchesToTheSystem() {
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.of(studentRow("openai", "gpt-x", 1)));
    storedKey("openai", CREDENTIAL, 2);

    assertThatThrownBy(() -> routing.choose(practice(THEN))).isInstanceOfSatisfying(StudentKeyException.class,
        failure -> assertThat(failure.reason()).isEqualTo("STUDENT_KEY_CHANGED"));
    verify(models, never()).pickSystem(any());
  }

  @Test
  void aKeyReplacedByAnotherCredentialBetweenStepsAlsoFailsWithChanged() {
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.of(studentRow("openai", "gpt-x", 1)));
    storedKey("openai", UUID.randomUUID(), 1);

    assertThatThrownBy(() -> routing.choose(practice(ONLY))).isInstanceOfSatisfying(StudentKeyException.class,
        failure -> assertThat(failure.reason()).isEqualTo("STUDENT_KEY_CHANGED"));
  }

  @Test
  void theDecisionIsSerializedByTheIdentityOfTheTurnBeforeReadingIt() {
    policy(THEN, pinned("openai", "gpt-x"));
    usable("openai", CREDENTIAL);
    storedKey("openai", CREDENTIAL, 3);
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.empty())
        .thenReturn(Optional.of(studentRow("openai", "gpt-x", 3)));

    routing.choose(practice(ONLY));

    var order = inOrder(turns);
    order.verify(turns).lockTurn(ORGANIZATION, STUDENT, ATTEMPT, "turn-1");
    order.verify(turns).find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1");
    var saved = ArgumentCaptor.forClass(TurnCredential.class);
    order.verify(turns).insertIfAbsent(saved.capture());
    assertThat(saved.getValue().attemptId()).isEqualTo(ATTEMPT);
    assertThat(saved.getValue().secretVersion()).isEqualTo(3);
  }

  @Test
  void theSameTurnIdInAnotherAttemptDoesNotRecoverTheRowOfTheFirst() {
    UUID other = UUID.randomUUID();
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.of(studentRow("openai", "gpt-x", 1)));
    when(turns.find(ORGANIZATION, STUDENT, other, "turn-1")).thenReturn(Optional.empty());
    storedKey("openai", CREDENTIAL, 1);
    policy(THEN);
    when(models.pickSystem(any())).thenReturn(Optional.empty());

    var choice = routing.choose(new ChoiceRequest(ORGANIZATION, AiCallDomain.ASSISTANT, Assistance.ASSISTED,
        ModelFunction.TUTOR, STUDENT, other, COURSE, "PRACTICE", THEN, "turn-1"));

    assertThat(choice.student()).isFalse();
    verify(turns, org.mockito.Mockito.times(2)).find(ORGANIZATION, STUDENT, other, "turn-1");
  }

  @Test
  void aSystemTurnPinsTheRealCredentialDeploymentAndModelOfTheChosenCandidate() {
    policy("SYSTEM_ONLY");
    when(models.pickSystem(any())).thenReturn(Optional.of(
        new ModelInvocationService.SystemPick(CREDENTIAL, DEPLOYMENT, "openai", "gpt-sys")));
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.empty())
        .thenReturn(Optional.of(systemRow(new CredentialChoice(Scope.SYSTEM, CREDENTIAL, "openai", "gpt-sys",
            DEPLOYMENT, false))));

    CredentialChoice choice = routing.choose(practice(THEN));

    var saved = ArgumentCaptor.forClass(TurnCredential.class);
    verify(turns).insertIfAbsent(saved.capture());
    assertThat(saved.getValue()).extracting(TurnCredential::credentialScope, TurnCredential::credentialId,
        TurnCredential::provider, TurnCredential::modelId, TurnCredential::deploymentId, TurnCredential::secretVersion)
        .containsExactly("SYSTEM", CREDENTIAL, "openai", "gpt-sys", DEPLOYMENT, null);
    assertThat(choice.pinnedSystem()).isTrue();
    assertThat(choice.deploymentId()).isEqualTo(DEPLOYMENT);
  }

  @Test
  void laterStepsOfASystemTurnKeepTheFixedCandidateEvenIfTheChainChanged() {
    when(turns.find(ORGANIZATION, STUDENT, ATTEMPT, "turn-1")).thenReturn(Optional.of(systemRow(
        new CredentialChoice(Scope.SYSTEM, CREDENTIAL, "openai", "gpt-sys", DEPLOYMENT, false))));
    when(models.pickSystem(any())).thenReturn(Optional.of(
        new ModelInvocationService.SystemPick(UUID.randomUUID(), UUID.randomUUID(), "gemini", "other")));

    CredentialChoice choice = routing.choose(practice(THEN));

    assertThat(choice).isEqualTo(new CredentialChoice(Scope.SYSTEM, CREDENTIAL, "openai", "gpt-sys", DEPLOYMENT, false));
    verify(models, never()).pickSystem(any());
  }

  @Test
  void withoutAUsableKeyTheMixedModeFallsToTheSystemAndFixesTheTurnThere() {
    policy(THEN, pinned("openai", "gpt-x"));
    when(keys.findUsable(any(), any(), anyCollection(), any())).thenReturn(Optional.empty());
    when(turns.find(any(), any(), any(), any())).thenReturn(Optional.empty()).thenReturn(Optional.of(
        systemRow(null)));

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

  private static TurnCredential studentRow(String provider, String model, int version) {
    return new TurnCredential(ORGANIZATION, "turn-1", STUDENT, COURSE, "STUDENT", CREDENTIAL, provider, model,
        DEPLOYMENT, NOW, ATTEMPT, version, null, null, null);
  }

  private static TurnCredential systemRow(CredentialChoice choice) {
    return new TurnCredential(ORGANIZATION, "turn-1", STUDENT, COURSE, "SYSTEM",
        choice == null ? null : choice.credentialId(), choice == null ? null : choice.provider(),
        choice == null ? null : choice.modelId(), choice == null ? null : choice.deploymentId(), NOW, ATTEMPT,
        null, null, null, null);
  }

  private void storedKey(String provider, UUID credential, int version) {
    when(keys.find(ORGANIZATION, STUDENT, provider)).thenReturn(Optional.of(new StoredKey(UUID.randomUUID(),
        ORGANIZATION, STUDENT, provider, credential, "ACTIVE", null, null, "byok-v1", NOW, NOW, null, null,
        "mask", 1, 0, version, null)));
  }

  private static ProviderException provider(ProviderFailureCategory category, int status) {
    return new ProviderException("PROVIDER_HTTP_" + status, "x", null, new ProviderFailure(category, status, false));
  }

  private static StoredKey stored(String provider, String reason) {
    return new StoredKey(UUID.randomUUID(), ORGANIZATION, STUDENT, provider, UUID.randomUUID(), "FAILING", reason,
        NOW, "byok-v1", NOW, NOW, null, null, "mask");
  }
}
