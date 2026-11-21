package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantTurnCredentialPort.TurnCredential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.ModelRetention;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort.StoredKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.ChoiceRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.CredentialChoice;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.FakeByokModels;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.NextTurnSource;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.RetentionClass;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsFixtures;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsService;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** La cadena de keys de un turno, sin base de datos: principal, respaldo y plataforma, las keys que
 * se saltean, el turno fijo y qué dice cada falla que usará el turno siguiente. */
class StudentKeyRoutingTest {
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ATTEMPT = UUID.randomUUID();
  private static final UUID SYSTEM_CREDENTIAL = UUID.randomUUID();
  private static final UUID SYSTEM_DEPLOYMENT = UUID.randomUUID();
  private static final String THEN = "STUDENT_THEN_SYSTEM";
  private static final String ONLY = "STUDENT_ONLY";
  private static final String TUTOR = CourseStudentKeyPolicyPort.TUTOR;
  private static final String CODE_AGENT = CourseStudentKeyPolicyPort.CODE_AGENT;
  private static final String MASK = "sk-...MASKSECRET";

  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final FunctionGate gate = mock(FunctionGate.class);
  private final FakeTurns turns = new FakeTurns();
  private final List<Key> store = new ArrayList<>();
  private final Map<String, UUID> deployments = new HashMap<>();
  private final List<FunctionModel> enabled = new ArrayList<>();
  private final Map<UUID, ModelRetention> retention = new HashMap<>();
  private final StudentKeySettingsService settings = StudentKeySettingsFixtures.allOn();
  private StudentKeyRouting routing;
  private StudentKeyCatalog catalog = new StudentKeyCatalog("openai,gemini", "byok-v1", FakeByokModels.openAiAndGemini(), false, settings);

  @BeforeEach
  void wire() {
    wireRouting();
    when(keys.list(ORGANIZATION, STUDENT)).thenAnswer(call -> store.stream()
        .sorted(Comparator.comparingInt((Key key) -> key.priority)).map(Key::stored).toList());
    when(keys.find(eq(ORGANIZATION), eq(STUDENT), anyString())).thenAnswer(call -> store.stream()
        .filter(key -> key.provider.equals(call.getArgument(2))).findFirst().map(Key::stored));
    when(keys.enabledDeployments(eq(ORGANIZATION), anyString(), any())).thenAnswer(call -> {
      java.util.Collection<UUID> asked = call.getArgument(2);
      return enabled.stream().filter(model -> model.function().equals(call.getArgument(1)))
          .map(FunctionModel::deploymentId).filter(asked::contains).collect(java.util.stream.Collectors.toSet());
    });
    when(keys.retentionOf(eq(ORGANIZATION), any())).thenAnswer(call -> {
      Map<UUID, ModelRetention> found = new HashMap<>();
      java.util.Collection<UUID> asked = call.getArgument(1);
      asked.forEach(id -> found.put(id, retention.getOrDefault(id, new ModelRetention(RetentionClass.FORCED_NO_STORE, false))));
      return found;
    });
    when(models.pickSystem(any())).thenReturn(Optional.of(new ModelInvocationService.SystemPick(SYSTEM_CREDENTIAL,
        SYSTEM_DEPLOYMENT, "openai", "sys-model")));
    doAnswer(call -> {
      Key key = byCredential(call.getArgument(0));
      key.failures++;
      key.reason = call.getArgument(1);
      key.failureAt = call.getArgument(2);
      return null;
    }).when(keys).recordFailure(any(), anyString(), any());
    doAnswer(call -> {
      Key key = byCredential(call.getArgument(0));
      key.failures++;
      key.status = StudentAssistantKeyPort.FAILING;
      key.reason = call.getArgument(1);
      key.failureAt = call.getArgument(2);
      return null;
    }).when(keys).markFailing(any(), anyString(), any());
    doAnswer(call -> {
      Key key = byCredential(call.getArgument(0));
      key.failures = 0;
      key.status = StudentAssistantKeyPort.ACTIVE;
      key.reason = null;
      key.failureAt = null;
      return null;
    }).when(keys).markActive(any());
  }

  private void wireRouting() {
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    routing = new StudentKeyRouting(keys,
        new StudentKeyChain(keys, policies, turns, catalog, settings, clock, Duration.ofMinutes(30)), turns, models,
        gate, clock);
  }

  // Fixtures

  private static final class Key {
    final UUID credential = UUID.randomUUID();
    final String provider;
    int priority;
    String status = StudentAssistantKeyPort.ACTIVE;
    String reason;
    Instant failureAt;
    int failures;
    int version = 1;

    Key(String providerParam, int priorityParam) {
      this.provider = providerParam;
      this.priority = priorityParam;
    }

    StoredKey stored() {
      return new StoredKey(UUID.randomUUID(), ORGANIZATION, STUDENT, provider, credential, status, reason, failureAt,
          "byok-v1", NOW, NOW, null, null, MASK, priority, failures, version, null);
    }
  }

  private Key byCredential(UUID credential) {
    return store.stream().filter(key -> key.credential.equals(credential)).findFirst().orElseThrow();
  }

  private Key key(String provider, int priority) {
    Key key = new Key(provider, priority);
    store.add(key);
    return key;
  }

  private UUID deployment(String provider, String function) {
    return deployments.computeIfAbsent(provider + "/" + function, ignored -> UUID.randomUUID());
  }

  private FunctionPin pin(String provider, String function) {
    return new FunctionPin(provider, function, deployment(provider, function), provider + "-" + function + "-model");
  }

  // Pins the course; every pin is also enabled by the admin unless the test removes it.
  private void policy(String mode, FunctionPin... pins) {
    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.of(new Policy(ORGANIZATION, COURSE, mode,
        "SYSTEM_ONLY", List.of(), UUID.randomUUID(), NOW, List.of(pins))));
    enabled.clear();
    for (FunctionPin pin : pins) {
      enabled.add(new FunctionModel(pin.provider(), pin.function(), pin.deploymentId(), pin.modelId(), pin.modelId(),
          pin.provider(), RetentionClass.FORCED_NO_STORE, false));
    }
  }

  private static ChoiceRequest request(Assistance assistance, String attemptMode, String mode, String turn) {
    return new ChoiceRequest(ORGANIZATION, AiCallDomain.ASSISTANT, assistance, assistance.modelFunction(), STUDENT,
        ATTEMPT, COURSE, attemptMode, mode, turn);
  }

  private static ChoiceRequest practice(String mode, String turn) {
    return request(Assistance.ASSISTED, "PRACTICE", mode, turn);
  }

  private static ChoiceRequest tutorPractice(String mode, String turn) {
    return request(Assistance.SOCRATIC_TUTOR, "PRACTICE", mode, turn);
  }

  // What the next turn really uses, as the source the error of the previous one promised.
  private NextTurnSource usedBy(ChoiceRequest request) {
    try {
      CredentialChoice choice = routing.choose(request);
      if (choice.student()) {
        return StudentKeyRouting.ROLE_PRIMARY.equals(choice.role())
            ? NextTurnSource.STUDENT_PRIMARY : NextTurnSource.STUDENT_BACKUP;
      }
      return NextTurnSource.SYSTEM;
    } catch (StudentKeyException none) {
      assertThat(none.nextTurnSource()).isEqualTo(NextTurnSource.NONE);
      return NextTurnSource.NONE;
    }
  }

  private static ProviderException provider(ProviderFailureCategory category, int status) {
    return new ProviderException("PROVIDER_HTTP_" + status, "x", null, new ProviderFailure(category, status, false));
  }

  private static ProviderException denied() {
    return provider(ProviderFailureCategory.ACCESS_DENIED, 401);
  }

  // A provider outage: it counts against the key, unlike an internal failure.
  private static ProviderException outage() {
    return provider(ProviderFailureCategory.TIMEOUT, 504);
  }

  // Tests: when the student key does not apply

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "ASSESSMENT", "EXAM", "practice", " PRACTICE", "OTHER"})
  void anAttemptThatIsNotExactlyPracticeNeverReadsNorWritesAnything(String attemptMode) {
    CredentialChoice choice = routing.choose(request(Assistance.AGENT, attemptMode, THEN, "turn-1"));

    assertThat(choice.scope()).isEqualTo(Scope.SYSTEM);
    assertThat(choice.routingReason()).isEqualTo("ORG");
    verifyNoInteractions(keys, policies, gate);
    assertThat(turns.rows).isEmpty();
  }

  @Test
  void aMissingTurnANonStudentModeAndAnotherDomainNeverReadNorWriteAnything() {
    assertThat(routing.choose(request(Assistance.ASSISTED, "PRACTICE", THEN, null)).student()).isFalse();
    assertThat(routing.choose(request(Assistance.ASSISTED, "PRACTICE", THEN, " ")).student()).isFalse();
    assertThat(routing.choose(request(Assistance.ASSISTED, "PRACTICE", "SYSTEM_ONLY", "t")).student()).isFalse();
    assertThat(routing.choose(request(Assistance.SOCRATIC_TUTOR, "PRACTICE", "SYSTEM_ONLY", "t")).student())
        .isFalse();
    assertThat(routing.choose(request(Assistance.ASSISTED, "PRACTICE", null, "t")).student()).isFalse();
    assertThat(routing.choose(new ChoiceRequest(ORGANIZATION, AiCallDomain.TUTOR, Assistance.ASSISTED,
        ModelFunction.CODE_AGENT, STUDENT, ATTEMPT, COURSE, "PRACTICE", THEN, "t")).student()).isFalse();
    verifyNoInteractions(keys, policies, gate);
    assertThat(turns.rows).isEmpty();
  }

  @Test
  void aPolicyThatDoesNotOfferTheKeyKeepsThePlainSystemPathWithoutAFallbackMark() {
    policy("SYSTEM_ONLY", pin("openai", CODE_AGENT));
    key("openai", 1);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.pinnedSystem()).isTrue();
    assertThat(choice.routingReason()).isEqualTo("ORG");
    assertThat(turns.rows.get("turn-1").skippedKeys()).isNull();
    verify(keys, never()).list(any(), any());
  }

  @Test
  void socraticTutorNeverEvaluatesStudentKeys() {
    policy(ONLY, pin("openai", CODE_AGENT));
    key("openai", 1);

    CredentialChoice socratic = routing.choose(tutorPractice(ONLY, "turn-1"));

    assertThat(socratic.student()).isFalse();
    assertThat(socratic.routingReason()).isEqualTo("ORG");
    assertThat(socratic.skipped()).isEmpty();
    assertThat(routing.resolve(tutorPractice(ONLY, null)).source()).isEqualTo(NextTurnSource.SYSTEM);
  }

  @Test
  void organizationOffNeverEvaluatesStudentKeys() {
    when(settings.studentKeysOn(ORGANIZATION)).thenReturn(false);
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.student()).isFalse();
    assertThat(choice.routingReason()).isEqualTo("ORG");
    assertThat(choice.skipped()).isEmpty();
    verify(keys, never()).list(any(), any());
  }

  // Tests: the frozen mode relaxes live (T1.1 to T1.6)

  private static final String SYSTEM_ONLY = "SYSTEM_ONLY";

  private StudentKeyLiveMode liveMode() {
    return new StudentKeyLiveMode(policies);
  }

  // The step as the service sends it: the frozen mode goes through the live one first.
  private ChoiceRequest live(String frozen, String turn) {
    return practice(liveMode().effective(ORGANIZATION, COURSE, frozen), turn);
  }

  @Test
  void aFrozenStudentOnlyAttemptWithoutKeyFallsToTheSystemWhenTheCourseNowAllowsIt() {
    policy(THEN, pin("openai", CODE_AGENT));

    CredentialChoice choice = routing.choose(live(ONLY, "turn-1"));

    assertThat(choice.scope()).isEqualTo(Scope.SYSTEM);
    assertThat(choice.routingReason()).isEqualTo("STUDENT_FALLBACK");
  }

  @Test
  void aFrozenFallbackAttemptIsNotHardenedWhenTheCourseNowRequiresTheKey() {
    policy(ONLY, pin("openai", CODE_AGENT));

    CredentialChoice choice = routing.choose(live(THEN, "turn-1"));

    assertThat(choice.routingReason()).isEqualTo("STUDENT_FALLBACK");
  }

  @Test
  void aFrozenSystemOnlyAttemptNeverStartsUsingTheStudentKey() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);

    CredentialChoice choice = routing.choose(live(SYSTEM_ONLY, "turn-1"));

    assertThat(choice.student()).isFalse();
    assertThat(choice.routingReason()).isEqualTo("ORG");
    verify(keys, never()).list(any(), any());
  }

  @Test
  void aFrozenStudentOnlyAttemptOnAStudentOnlyCourseStillFailsWithoutKey() {
    policy(ONLY, pin("openai", CODE_AGENT));

    assertThatThrownBy(() -> routing.choose(live(ONLY, "turn-1"))).isInstanceOfSatisfying(
        StudentKeyException.class, failure -> assertThat(failure.reason()).isEqualTo("STUDENT_KEY_REQUIRED"));
  }

  // Characterization: the same answer with and without the live mode.
  @Test
  void whenTheCourseDoesNotOfferTheFallbackTheLiveModeChangesNothing() {
    policy(SYSTEM_ONLY, pin("openai", CODE_AGENT));
    assertThat(liveMode().effective(ORGANIZATION, COURSE, ONLY)).isEqualTo(ONLY);
    assertThat(routing.choose(live(ONLY, "turn-1")).routingReason()).isEqualTo("ORG");
    assertThat(routing.choose(practice(ONLY, "turn-2")).routingReason()).isEqualTo("ORG");

    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.empty());
    assertThat(liveMode().effective(ORGANIZATION, COURSE, ONLY)).isEqualTo(ONLY);
    assertThat(routing.choose(live(ONLY, "turn-3")).routingReason()).isEqualTo("ORG");
    assertThat(routing.choose(practice(ONLY, "turn-4")).routingReason()).isEqualTo("ORG");
  }

  @Test
  void whenTheOrganizationSwitchIsOffTheLiveModeChangesNothingToo() {
    when(settings.studentKeysOn(ORGANIZATION)).thenReturn(false);
    policy(THEN, pin("openai", CODE_AGENT));

    assertThat(routing.choose(live(ONLY, "turn-1")).routingReason()).isEqualTo("ORG");
    assertThat(routing.choose(practice(ONLY, "turn-2")).routingReason()).isEqualTo("ORG");
  }

  @Test
  void aTurnAlreadyStartedKeepsItsDecisionAndTheNextOneAppliesTheRelaxedMode() {
    policy(ONLY, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);
    CredentialChoice first = routing.choose(live(ONLY, "turn-1"));
    assertThat(first.student()).isTrue();

    policy(THEN, pin("openai", CODE_AGENT));
    assertThat(routing.choose(live(ONLY, "turn-1")).credentialId()).isEqualTo(primary.credential);

    store.clear();
    assertThat(routing.choose(live(ONLY, "turn-2")).routingReason()).isEqualTo("STUDENT_FALLBACK");
  }

  // Tests: the chain of the turn (AC-69, AC-70)

  @Test
  void offeringTheStudentKeyFollowsTheTurnAlreadyFixedAndFailsInStudentOnlyWithTheKeyReason() {
    policy(ONLY, pin("openai", CODE_AGENT));
    // Without a key a new turn fails with the reason of the key, as the invocation would.
    assertThatThrownBy(() -> routing.offersStudentKey(practice(ONLY, "turn-1")))
        .isInstanceOf(StudentKeyException.class);
    key("openai", 1);
    assertThat(routing.offersStudentKey(practice(ONLY, "turn-1"))).isTrue();
    routing.choose(practice(ONLY, "turn-1"));
    // A key that went away later does not cut the following step of the same fixed turn.
    store.clear();
    assertThat(routing.offersStudentKey(practice(ONLY, "turn-1"))).isTrue();
    assertThat(routing.offersStudentKey(practice("SYSTEM_ONLY", "turn-1"))).isFalse();
  }

  @Test
  void aUsablePrimaryKeyIsUsedWithTheModelThePolicyPinnedForTheFunction() {
    policy(THEN, pin("openai", CODE_AGENT), pin("openai", TUTOR), pin("gemini", CODE_AGENT));
    Key primary = key("openai", 1);
    key("gemini", 2);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.student()).isTrue();
    assertThat(choice.credentialId()).isEqualTo(primary.credential);
    assertThat(choice.provider()).isEqualTo("openai");
    assertThat(choice.modelId()).isEqualTo("openai-code_agent-model");
    assertThat(choice.deploymentId()).isEqualTo(deployment("openai", CODE_AGENT));
    assertThat(choice.role()).isEqualTo("PRIMARY");
    assertThat(choice.routingReason()).isEqualTo("STUDENT");
    assertThat(choice.skipped()).isEmpty();
    TurnCredential row = turns.rows.get("turn-1");
    assertThat(row.keyRole()).isEqualTo("PRIMARY");
    assertThat(row.secretVersion()).isEqualTo(1);
    assertThat(row.skippedKeys()).isEqualTo("[]");
  }

  @Test
  void theOrderOfTheStudentDecidesNotThePositionOfTheModelsOfTheCourse() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    key("openai", 2);
    Key first = key("gemini", 1);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.credentialId()).isEqualTo(first.credential);
    assertThat(choice.provider()).isEqualTo("gemini");
  }

  @Test
  void theSocraticTutorStaysOnTheSystemKeyAndAskAndAgentUseTheCodeAgentModel() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);

    CredentialChoice socratic = routing.choose(request(Assistance.SOCRATIC_TUTOR, "PRACTICE", THEN, "t-1"));
    CredentialChoice ask = routing.choose(request(Assistance.ASSISTED, "PRACTICE", THEN, "t-2"));
    CredentialChoice agent = routing.choose(request(Assistance.AGENT, "PRACTICE", ONLY, "t-3"));

    assertThat(socratic.student()).isFalse();
    assertThat(socratic.routingReason()).isEqualTo("ORG");
    assertThat(socratic.deploymentId()).isEqualTo(SYSTEM_DEPLOYMENT);
    assertThat(ask.deploymentId()).isEqualTo(deployment("openai", CODE_AGENT));
    assertThat(agent.deploymentId()).isEqualTo(deployment("openai", CODE_AGENT));
    assertThat(agent.modelId()).isEqualTo("openai-code_agent-model");
  }

  @Test
  void aBackupKeyUsesTheModelPinnedForItsOwnProviderAndFunctionAndIsLabelledAsBackup() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    key("openai", 1).status = StudentAssistantKeyPort.SUSPENDED;
    Key backup = key("gemini", 2);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.credentialId()).isEqualTo(backup.credential);
    assertThat(choice.modelId()).isEqualTo("gemini-code_agent-model");
    assertThat(choice.role()).isEqualTo("BACKUP");
    assertThat(choice.routingReason()).isEqualTo("STUDENT_BACKUP");
    assertThat(choice.skipped()).containsExactly(new SkippedKey("openai", "suspended"));
  }

  @Test
  void aPrimaryKeyOfAProviderTheCourseDoesNotAdmitIsSkippedAndTheBackupServesFromTheFirstTurn() {
    policy(THEN, pin("gemini", CODE_AGENT));
    key("openai", 1);
    Key backup = key("gemini", 2);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.credentialId()).isEqualTo(backup.credential);
    assertThat(choice.skipped()).containsExactly(new SkippedKey("openai", "provider_not_admitted"));
    assertThat(turns.rows.get("turn-1").skippedKeys()).contains("provider_not_admitted").contains("openai")
        .doesNotContain(MASK).doesNotContain("sk-");
  }

  @Test
  void theSocraticLevelNeverEvaluatesTheChainEvenWithoutATutorPin() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);

    CredentialChoice socratic = routing.choose(request(Assistance.SOCRATIC_TUTOR, "PRACTICE", THEN, "t-1"));
    CredentialChoice agent = routing.choose(request(Assistance.AGENT, "PRACTICE", THEN, "t-2"));

    assertThat(socratic.student()).isFalse();
    assertThat(socratic.routingReason()).isEqualTo("ORG");
    assertThat(socratic.skipped()).isEmpty();
    assertThat(agent.student()).isTrue();
  }

  @Test
  void aModelTheAdminDidNotEnableForTheFunctionIsNeverCalledAndTheKeyIsSkipped() {
    policy(THEN, pin("openai", CODE_AGENT));
    enabled.clear();
    key("openai", 1);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.student()).isFalse();
    assertThat(choice.skipped()).containsExactly(new SkippedKey("openai", "no_model_for_function"));
  }

  @Test
  void aModelEnabledForTheOtherFunctionOnlyDoesNotCountEither() {
    FunctionPin pinned = pin("openai", CODE_AGENT);
    policy(THEN, pinned);
    enabled.clear();
    enabled.add(new FunctionModel("openai", TUTOR, pinned.deploymentId(), pinned.modelId(), pinned.modelId(),
        "openai", RetentionClass.FORCED_NO_STORE, false));
    key("openai", 1);

    assertThat(routing.choose(practice(THEN, "turn-1")).skipped())
        .containsExactly(new SkippedKey("openai", "no_model_for_function"));
  }

  @Test
  void withNoKeyAdmittedTheMixedModeFallsToThePlatformAndMarksTheTurnAsAFallback() {
    policy(THEN, pin("gemini", CODE_AGENT));
    key("openai", 1);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.student()).isFalse();
    assertThat(choice.pinnedSystem()).isTrue();
    assertThat(choice.credentialId()).isEqualTo(SYSTEM_CREDENTIAL);
    assertThat(choice.routingReason()).isEqualTo("STUDENT_FALLBACK");
    assertThat(choice.skipped()).containsExactly(new SkippedKey("openai", "provider_not_admitted"));
    TurnCredential row = turns.rows.get("turn-1");
    assertThat(row.credentialScope()).isEqualTo("SYSTEM");
    assertThat(row.credentialId()).isEqualTo(SYSTEM_CREDENTIAL);
    assertThat(row.deploymentId()).isEqualTo(SYSTEM_DEPLOYMENT);
    assertThat(row.modelId()).isEqualTo("sys-model");
  }

  @Test
  void withoutAnyKeyTheMixedModeFallsToThePlatformToo() {
    policy(THEN, pin("openai", CODE_AGENT));

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.pinnedSystem()).isTrue();
    assertThat(choice.routingReason()).isEqualTo("STUDENT_FALLBACK");
    assertThat(choice.skipped()).isEmpty();
  }

  @Test
  void withNoKeyAdmittedTheStrictModeIs424WithNoNextSourceAndNothingIsPinned() {
    policy(ONLY, pin("gemini", CODE_AGENT));
    key("openai", 1);

    assertThatThrownBy(() -> routing.choose(practice(ONLY, "turn-1"))).isInstanceOfSatisfying(
        StudentKeyException.class, failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_REQUIRED");
          assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.NONE);
          assertThat(failure.skippedKeys()).containsExactly(new SkippedKey("openai", "provider_not_admitted"));
        });
    assertThat(turns.rows).isEmpty();
  }

  @Test
  void theStrictModeReportsWhyTheStoredKeyDoesNotServe() {
    policy(ONLY, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    Key quota = key("openai", 1);
    quota.status = StudentAssistantKeyPort.FAILING;
    quota.reason = "STUDENT_KEY_QUOTA";
    quota.failureAt = NOW.minusSeconds(60);
    key("gemini", 2).status = StudentAssistantKeyPort.SUSPENDED;

    assertThatThrownBy(() -> routing.choose(practice(ONLY, "turn-1"))).isInstanceOfSatisfying(
        StudentKeyException.class, failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_QUOTA");
          assertThat(failure.skippedKeys()).containsExactly(new SkippedKey("openai", "quota_cooldown"),
              new SkippedKey("gemini", "suspended"));
        });
  }

  @Test
  void aSuspendedOnlyKeyOfTheStrictModeIsReportedAsSuspended() {
    policy(ONLY, pin("openai", CODE_AGENT));
    key("openai", 1).status = StudentAssistantKeyPort.SUSPENDED;

    assertThatThrownBy(() -> routing.choose(practice(ONLY, "turn-1"))).isInstanceOfSatisfying(
        StudentKeyException.class, failure -> assertThat(failure.reason()).isEqualTo("STUDENT_KEY_SUSPENDED"));
  }

  @Test
  void aKeyThatFailedByInvalidCredentialIsSkippedAsFailingAndOneWithoutQuotaReturnsAfterTheWait() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    Key invalid = key("openai", 1);
    invalid.status = StudentAssistantKeyPort.FAILING;
    invalid.reason = "STUDENT_KEY_INVALID";
    invalid.failureAt = NOW.minus(Duration.ofDays(2));
    Key quota = key("gemini", 2);
    quota.status = StudentAssistantKeyPort.FAILING;
    quota.reason = "STUDENT_KEY_QUOTA";
    quota.failureAt = NOW.minus(Duration.ofHours(1));

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.credentialId()).isEqualTo(quota.credential);
    assertThat(choice.skipped()).containsExactly(new SkippedKey("openai", "failing"));
  }

  // Tests: the failure tells the truth about the next turn (AC-6, AC-69)

  @Test
  void aFailedPrimaryWithAUsableBackupMovesTheNextTurnToTheBackupAndNeverTheSameTurn() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    Key primary = key("openai", 1);
    Key backup = key("gemini", 2);
    CredentialChoice first = routing.choose(practice(THEN, "turn-1"));

    StudentKeyException failure = routing.failed(first, denied());

    assertThat(failure.reason()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.STUDENT_BACKUP);
    assertThat(turns.rows.get("turn-1").nextTurnSource()).isEqualTo("STUDENT_BACKUP");
    assertThat(primary.status).isEqualTo(StudentAssistantKeyPort.FAILING);
    // Later steps of the same turn keep the primary key: the backup never serves inside the turn.
    CredentialChoice sameTurn = routing.choose(practice(THEN, "turn-1"));
    assertThat(sameTurn.credentialId()).isEqualTo(primary.credential);
    CredentialChoice next = routing.choose(practice(THEN, "turn-2"));
    assertThat(next.credentialId()).isEqualTo(backup.credential);
    assertThat(next.modelId()).isEqualTo("gemini-code_agent-model");
    assertThat(next.routingReason()).isEqualTo("STUDENT_BACKUP");
  }

  @Test
  void bothKeysFailedWithTheMixedModeGoToThePlatform() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    key("openai", 1);
    key("gemini", 2);
    routing.failed(routing.choose(practice(THEN, "turn-1")), denied());
    CredentialChoice backup = routing.choose(practice(THEN, "turn-2"));

    StudentKeyException failure = routing.failed(backup, denied());

    assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.SYSTEM);
    CredentialChoice next = routing.choose(practice(THEN, "turn-3"));
    assertThat(next.pinnedSystem()).isTrue();
    assertThat(next.routingReason()).isEqualTo("STUDENT_FALLBACK");
  }

  @Test
  void bothKeysFailedWithTheStrictModeCutTheAssistantAndSayNoneBeforeAndAfter() {
    policy(ONLY, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    key("openai", 1);
    key("gemini", 2);
    routing.failed(routing.choose(practice(ONLY, "turn-1")), denied());
    CredentialChoice backup = routing.choose(practice(ONLY, "turn-2"));

    StudentKeyException failure = routing.failed(backup, denied());

    assertThat(failure.reason()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.NONE);
    assertThat(usedBy(practice(ONLY, "turn-3"))).isEqualTo(NextTurnSource.NONE);
  }

  @Test
  void aQuotaFailureOfTheOnlyKeyMovesTheNextTurnToThePlatformOrCutsItByMode() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);
    StudentKeyException mixed = routing.failed(routing.choose(practice(THEN, "turn-1")),
        provider(ProviderFailureCategory.CAPACITY_LIMITED, 429));
    assertThat(mixed.reason()).isEqualTo("STUDENT_KEY_QUOTA");
    assertThat(mixed.nextTurnSource()).isEqualTo(NextTurnSource.SYSTEM);
    assertThat(usedBy(practice(THEN, "turn-2"))).isEqualTo(NextTurnSource.SYSTEM);

    store.clear();
    turns.rows.clear();
    key("openai", 1);
    StudentKeyException strict = routing.failed(routing.choose(practice(ONLY, "turn-1")),
        provider(ProviderFailureCategory.CAPACITY_LIMITED, 429));
    assertThat(strict.nextTurnSource()).isEqualTo(NextTurnSource.NONE);
    assertThat(usedBy(practice(ONLY, "turn-2"))).isEqualTo(NextTurnSource.NONE);
  }

  @Test
  void aGenericFailureKeepsTheKeyActiveCountsItAndTheNextTurnFollowsTheSourceItReturned() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    Key primary = key("openai", 1);
    Key backup = key("gemini", 2);

    StudentKeyException failure = routing.failed(routing.choose(practice(THEN, "turn-1")),
        outage());

    assertThat(failure.reason()).isEqualTo("STUDENT_KEY_FAILED");
    assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.STUDENT_BACKUP);
    assertThat(primary.status).isEqualTo(StudentAssistantKeyPort.ACTIVE);
    assertThat(primary.failures).isEqualTo(1);
    verify(keys, never()).markFailing(any(), anyString(), any());
    assertThat(routing.choose(practice(THEN, "turn-2")).credentialId()).isEqualTo(backup.credential);
  }

  @Test
  void aGenericFailureOfTheOnlyKeyGoesToThePlatformInTheMixedModeAndRetriesTheKeyInTheStrictOne() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);
    StudentKeyException mixed = routing.failed(routing.choose(practice(THEN, "turn-1")),
        outage());
    assertThat(mixed.nextTurnSource()).isEqualTo(NextTurnSource.SYSTEM);
    assertThat(usedBy(practice(THEN, "turn-2"))).isEqualTo(NextTurnSource.SYSTEM);

    store.clear();
    turns.rows.clear();
    key("openai", 1);
    StudentKeyException strict = routing.failed(routing.choose(practice(ONLY, "turn-1")),
        outage());
    // The key is still active: cutting the assistant for an outage would have no way out.
    assertThat(strict.nextTurnSource()).isEqualTo(NextTurnSource.STUDENT_PRIMARY);
    assertThat(usedBy(practice(ONLY, "turn-2"))).isEqualTo(NextTurnSource.STUDENT_PRIMARY);
  }

  @Test
  void aKeyThatRecoveredBetweenTurnsWinsOverTheSourceTheFailureHadPromised() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    Key primary = key("openai", 1);
    key("gemini", 2);
    StudentKeyException failure = routing.failed(routing.choose(practice(THEN, "turn-1")),
        outage());
    assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.STUDENT_BACKUP);

    // A successful connection test or a rotation resets the key.
    primary.failures = 0;
    primary.reason = null;

    assertThat(usedBy(practice(THEN, "turn-2"))).isEqualTo(NextTurnSource.STUDENT_PRIMARY);
  }

  @Test
  void aRotatedKeyIsNotAvoidedEvenIfItsFailureCounterIsNotZero() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key only = key("openai", 1);
    routing.failed(routing.choose(practice(THEN, "turn-1")), outage());

    only.version = 2;

    assertThat(usedBy(practice(THEN, "turn-2"))).isEqualTo(NextTurnSource.STUDENT_PRIMARY);
  }

  @Test
  void aPolicyThatChangedBetweenTurnsWinsOverTheSourceTheFailureHadPromised() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    key("openai", 1);
    key("gemini", 2);
    StudentKeyException failure = routing.failed(routing.choose(practice(THEN, "turn-1")), denied());
    assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.STUDENT_BACKUP);

    policy("SYSTEM_ONLY", pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));

    assertThat(usedBy(practice(THEN, "turn-2"))).isEqualTo(NextTurnSource.SYSTEM);
  }

  @Test
  void aPolicyThatDroppedTheBackupProviderChangesWhatTheNextTurnUses() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    key("openai", 1);
    key("gemini", 2);
    routing.failed(routing.choose(practice(THEN, "turn-1")), denied());

    policy(THEN, pin("openai", CODE_AGENT));

    assertThat(usedBy(practice(THEN, "turn-2"))).isEqualTo(NextTurnSource.SYSTEM);
  }

  // Tests: two steps of the same turn finishing in either order (AC-6)

  @Test
  void aSuccessThatFinishesAfterAFailureOfTheSameTurnDoesNotUndoTheFailure() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    Key primary = key("openai", 1);
    Key backup = key("gemini", 2);
    CredentialChoice stepA = routing.choose(practice(THEN, "turn-1"));
    CredentialChoice stepB = routing.choose(practice(THEN, "turn-1"));

    StudentKeyException failure = routing.failed(stepA, denied());
    routing.succeeded(stepB);

    assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.STUDENT_BACKUP);
    assertThat(primary.status).isEqualTo(StudentAssistantKeyPort.FAILING);
    assertThat(turns.rows.get("turn-1").nextTurnSource()).isEqualTo("STUDENT_BACKUP");
    assertThat(routing.choose(practice(THEN, "turn-2")).credentialId()).isEqualTo(backup.credential);
    verify(keys, never()).markActive(primary.credential);
  }

  @Test
  void aFailureThatFinishesAfterASuccessOfTheSameTurnStillRecordsItsSource() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    Key primary = key("openai", 1);
    Key backup = key("gemini", 2);
    CredentialChoice stepA = routing.choose(practice(THEN, "turn-1"));
    CredentialChoice stepB = routing.choose(practice(THEN, "turn-1"));

    routing.succeeded(stepB);
    StudentKeyException failure = routing.failed(stepA, denied());

    assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.STUDENT_BACKUP);
    assertThat(primary.status).isEqualTo(StudentAssistantKeyPort.FAILING);
    assertThat(routing.choose(practice(THEN, "turn-2")).credentialId()).isEqualTo(backup.credential);
  }

  @Test
  void twoFailuresOfTheSameTurnCountOnceAndReturnTheSameSource() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);
    CredentialChoice stepA = routing.choose(practice(THEN, "turn-1"));
    CredentialChoice stepB = routing.choose(practice(THEN, "turn-1"));

    StudentKeyException first = routing.failed(stepA, outage());
    StudentKeyException second = routing.failed(stepB, outage());

    assertThat(first.nextTurnSource()).isEqualTo(NextTurnSource.SYSTEM);
    assertThat(second.nextTurnSource()).isEqualTo(NextTurnSource.SYSTEM);
    assertThat(primary.failures).isEqualTo(1);
  }

  @Test
  void theDecisionAndEveryOutcomeAreSerializedByTheIdentityOfTheTurn() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));
    routing.succeeded(choice);
    routing.failed(choice, denied());

    assertThat(turns.locks).containsExactly("turn-1", "turn-1", "turn-1");
  }

  // Tests: the turn is fixed (AC-4, AC-5, AC-8)

  @Test
  void aTurnAlreadyFixedIsUsedAsIsEvenIfThePolicyDisappeared() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);
    routing.choose(practice(THEN, "turn-1"));
    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.empty());

    CredentialChoice choice = routing.choose(practice(ONLY, "turn-1"));

    assertThat(choice.student()).isTrue();
    assertThat(choice.credentialId()).isEqualTo(primary.credential);
    assertThat(turns.rows).hasSize(1);
  }

  @Test
  void aFixedSystemTurnStaysOnTheSystemEvenIfAKeyAppeared() {
    policy(THEN, pin("openai", CODE_AGENT));
    CredentialChoice first = routing.choose(practice(THEN, "turn-1"));
    key("openai", 1);

    CredentialChoice later = routing.choose(practice(THEN, "turn-1"));

    assertThat(first.pinnedSystem()).isTrue();
    assertThat(later.student()).isFalse();
    assertThat(later.credentialId()).isEqualTo(SYSTEM_CREDENTIAL);
    assertThat(later.routingReason()).isEqualTo("STUDENT_FALLBACK");
  }

  @Test
  void laterStepsOfASystemTurnKeepTheFixedCandidateEvenIfTheChainChanged() {
    policy("SYSTEM_ONLY", pin("openai", CODE_AGENT));
    routing.choose(practice(THEN, "turn-1"));
    when(models.pickSystem(any())).thenReturn(Optional.of(
        new ModelInvocationService.SystemPick(UUID.randomUUID(), UUID.randomUUID(), "gemini", "other")));

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.credentialId()).isEqualTo(SYSTEM_CREDENTIAL);
    assertThat(choice.deploymentId()).isEqualTo(SYSTEM_DEPLOYMENT);
    assertThat(choice.modelId()).isEqualTo("sys-model");
    assertThat(choice.routingReason()).isEqualTo("ORG");
    verify(models).pickSystem(any());
  }

  @Test
  void theSkippedKeysOfTheDecisionTravelWithEveryStepOfTheTurn() {
    policy(THEN, pin("gemini", CODE_AGENT));
    key("openai", 1);
    key("gemini", 2);
    routing.choose(practice(THEN, "turn-1"));

    CredentialChoice later = routing.choose(practice(THEN, "turn-1"));

    assertThat(later.skipped()).containsExactly(new SkippedKey("openai", "provider_not_admitted"));
    assertThat(later.role()).isEqualTo("BACKUP");
  }

  @Test
  void aFixedTurnWhoseKeyIsGoneIsChangedAndNeverSwitches() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);
    routing.choose(practice(THEN, "turn-1"));
    store.remove(primary);

    assertThatThrownBy(() -> routing.choose(practice(THEN, "turn-1"))).isInstanceOfSatisfying(
        StudentKeyException.class, failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_CHANGED");
          assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.SYSTEM);
        });
    verify(models, never()).pickSystem(any());
  }

  @Test
  void aKeyRotatedBetweenTwoStepsOfTheTurnFailsWithChangedAndTheNextSourceIsTheRealOne() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);
    routing.choose(practice(THEN, "turn-1"));
    primary.version = 2;

    assertThatThrownBy(() -> routing.choose(practice(THEN, "turn-1"))).isInstanceOfSatisfying(
        StudentKeyException.class, failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_CHANGED");
          assertThat(failure.nextTurnSource()).isEqualTo(NextTurnSource.STUDENT_PRIMARY);
        });
  }

  @Test
  void aKeyReplacedByAnotherCredentialBetweenStepsAlsoFailsWithChanged() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);
    routing.choose(practice(ONLY, "turn-1"));
    store.remove(primary);
    key("openai", 1);

    assertThatThrownBy(() -> routing.choose(practice(ONLY, "turn-1"))).isInstanceOfSatisfying(
        StudentKeyException.class, failure -> assertThat(failure.reason()).isEqualTo("STUDENT_KEY_CHANGED"));
  }

  @Test
  void theSameTurnIdInAnotherAttemptDoesNotRecoverTheRowOfTheFirst() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);
    routing.choose(practice(THEN, "turn-1"));
    UUID other = UUID.randomUUID();

    CredentialChoice choice = routing.choose(new ChoiceRequest(ORGANIZATION, AiCallDomain.ASSISTANT,
        Assistance.ASSISTED, ModelFunction.CODE_AGENT, STUDENT, other, COURSE, "PRACTICE", THEN, "turn-1"));

    assertThat(choice.student()).isTrue();
    assertThat(turns.rows).hasSize(2);
  }

  // Tests: the gate and the query without effects

  @Test
  void aRejectionOfTheGateStopsTheTurnBeforeAnyKeyIsReadOrWritten() {
    doThrow(FunctionGateException.disabled("code_agent")).when(gate).require(any());
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);

    assertThatThrownBy(() -> routing.choose(practice(THEN, "turn-1"))).isInstanceOf(FunctionGateException.class);

    verifyNoInteractions(keys);
    assertThat(turns.rows).isEmpty();
    assertThat(turns.locks).isEmpty();
  }

  @Test
  void resolvingTheChainWritesNothingAndTouchesNoKey() {
    policy(ONLY, pin("gemini", CODE_AGENT));
    key("openai", 1);
    key("gemini", 2);

    StudentKeyRouting.Resolution resolution = routing.resolve(practice(ONLY, null));

    assertThat(resolution.source()).isEqualTo(NextTurnSource.STUDENT_BACKUP);
    assertThat(resolution.provider()).isEqualTo("gemini");
    assertThat(resolution.skipped()).containsExactly(new SkippedKey("openai", "provider_not_admitted"));
    assertThat(turns.rows).isEmpty();
    assertThat(turns.locks).isEmpty();
    verify(keys, never()).markActive(any());
    verify(keys, never()).markFailing(any(), any(), any());
    verify(keys, never()).recordFailure(any(), any(), any());
    verify(keys, never()).touchLastUsed(any(), any());
  }

  @Test
  void resolvingReportsThePlatformTheCutAndThePlainSystemPath() {
    policy(THEN, pin("gemini", CODE_AGENT));
    key("openai", 1);
    assertThat(routing.resolve(practice(THEN, null)).source()).isEqualTo(NextTurnSource.SYSTEM);

    policy(ONLY, pin("gemini", CODE_AGENT));
    StudentKeyRouting.Resolution cut = routing.resolve(practice(ONLY, null));
    assertThat(cut.source()).isEqualTo(NextTurnSource.NONE);
    assertThat(cut.unavailableReason()).isNotNull();

    policy("SYSTEM_ONLY", pin("gemini", CODE_AGENT));
    assertThat(routing.resolve(practice(THEN, null)).source()).isEqualTo(NextTurnSource.SYSTEM);
    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.empty());
    assertThat(routing.resolve(practice(THEN, null)).source()).isEqualTo(NextTurnSource.SYSTEM);
  }

  // Tests: only a provider failure counts against the key of the student

  @Test
  void onlyAFailureOfTheProviderCountsAgainstTheKey() {
    assertThat(StudentKeyRouting.providerFault(outage())).isTrue();
    assertThat(StudentKeyRouting.providerFault(new RuntimeException("wrapped", denied()))).isTrue();
    assertThat(StudentKeyRouting.providerFault(new IllegalStateException("internal"))).isFalse();
    assertThat(StudentKeyRouting.providerFault(new RuntimeException("no cause"))).isFalse();
  }

  @Test
  void anInternalFailureNeitherMarksTheKeyNorAddsToItsStreak() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);
    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThatThrownBy(() -> routing.failed(choice, new IllegalStateException("internal")))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(primary.failures).isZero();
    assertThat(primary.status).isEqualTo(StudentAssistantKeyPort.ACTIVE);
    verify(keys, never()).recordFailure(any(), anyString(), any());
    verify(keys, never()).markFailing(any(), anyString(), any());
    assertThat(turns.rows.values().stream().allMatch(row -> row.nextTurnSource() == null)).isTrue();
  }

  // Tests: retention of the pinned model (any provider)

  @Test
  void aModelWithUnknownRetentionIsSkippedForTheCodeAgentAndTheTutorResolvesBySystem() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);
    UUID codeAgentModel = deployment("openai", CODE_AGENT);
    retention.put(codeAgentModel, new ModelRetention(RetentionClass.UNKNOWN, false));

    CredentialChoice assisted = routing.choose(practice(THEN, "turn-1"));
    CredentialChoice tutor = routing.choose(tutorPractice(THEN, "turn-2"));

    assertThat(assisted.student()).isFalse();
    assertThat(assisted.skipped()).containsExactly(new SkippedKey("openai", "retention_not_allowed"));
    assertThat(tutor.student()).isFalse();
    assertThat(tutor.routingReason()).isEqualTo("ORG");
    assertThat(tutor.deploymentId()).isEqualTo(SYSTEM_DEPLOYMENT);
    assertThat(tutor.skipped()).isEmpty();
  }

  @Test
  void anAdminAcceptanceOrAKnownRetentionLetsTheModelServeAssistedAndAgent() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);
    UUID model = deployment("openai", CODE_AGENT);

    retention.put(model, new ModelRetention(RetentionClass.UNKNOWN, true));
    assertThat(routing.choose(practice(THEN, "turn-1")).student()).isTrue();

    retention.put(model, new ModelRetention(RetentionClass.OWNER_VISIBLE_POSSIBLE, false));
    assertThat(routing.choose(practice(THEN, "turn-2")).student()).isFalse();

    retention.put(model, new ModelRetention(RetentionClass.NOT_VISIBLE_TO_OWNER, false));
    assertThat(routing.choose(practice(THEN, "turn-3")).student()).isTrue();
  }

  @Test
  void theStrictModeAnswersWithAClearReasonWhenRetentionRulesTheOnlyKeyOut() {
    policy(ONLY, pin("openai", CODE_AGENT));
    key("openai", 1);
    retention.put(deployment("openai", CODE_AGENT), new ModelRetention(RetentionClass.UNKNOWN, false));

    assertThatThrownBy(() -> routing.choose(practice(ONLY, "turn-1")))
        .isInstanceOfSatisfying(StudentKeyException.class, failure -> {
          assertThat(failure.reason()).isEqualTo("STUDENT_KEY_RETENTION_NOT_ALLOWED");
          assertThat(failure.skippedKeys()).containsExactly(new SkippedKey("openai", "retention_not_allowed"));
        });
  }

  // Tests: provider switched off in the configuration (RL10B A1)

  @Test
  void aProviderRemovedFromTheAdmittedListIsSkippedInTheTurnEvenWithItsKeyAndPinSaved() {
    catalog = new StudentKeyCatalog("openai", "byok-v1", FakeByokModels.openAiAndGemini(), false, settings);
    wireRouting();
    policy(THEN, pin("gemini", CODE_AGENT));
    key("gemini", 1);

    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));

    assertThat(choice.student()).isFalse();
    assertThat(choice.skipped()).containsExactly(new SkippedKey("gemini", "provider_not_admitted"));
  }

  @Test
  void theViewResolutionAgreesWithTheTurnWhenTheProviderIsSwitchedOff() {
    catalog = new StudentKeyCatalog("openai", "byok-v1", FakeByokModels.openAiAndGemini(), false, settings);
    wireRouting();
    policy(THEN, pin("gemini", CODE_AGENT), pin("openai", CODE_AGENT));
    key("gemini", 1);
    Key openai = key("openai", 2);

    StudentKeyRouting.Resolution view = routing.resolve(practice(THEN, null));
    CredentialChoice turn = routing.choose(practice(THEN, "turn-1"));

    assertThat(view.provider()).isEqualTo("openai");
    assertThat(view.skipped()).containsExactly(new SkippedKey("gemini", "provider_not_admitted"));
    assertThat(turn.credentialId()).isEqualTo(openai.credential);
    assertThat(turn.skipped()).isEqualTo(view.skipped());
  }

  @Test
  void theStrictModeIsCutWhenTheOnlyKeyBelongsToAProviderSwitchedOff() {
    catalog = new StudentKeyCatalog("openai", "byok-v1", FakeByokModels.openAiAndGemini(), false, settings);
    wireRouting();
    policy(ONLY, pin("gemini", CODE_AGENT));
    key("gemini", 1);

    assertThatThrownBy(() -> routing.choose(practice(ONLY, "turn-1"))).isInstanceOf(StudentKeyException.class);
    assertThat(routing.resolve(practice(ONLY, null)).source()).isEqualTo(NextTurnSource.NONE);
  }

  // Tests: the attempt pinned in the row of the turn (RL10B A2)

  @Test
  void theAttemptThatTheGateComparesIsTheOneOfTheRowNotTheOneOfTheRequest() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);
    CredentialChoice choice = routing.choose(practice(THEN, "turn-1"));
    assertThat(routing.pinnedAttemptId(choice)).contains(ATTEMPT);

    UUID other = UUID.randomUUID();
    turns.rows.replaceAll((id, row) -> new TurnCredential(row.organizationId(), row.turnId(), row.studentId(),
        row.courseId(), row.credentialScope(), row.credentialId(), row.provider(), row.modelId(), row.deploymentId(),
        row.createdAt(), other, row.secretVersion(), row.keyRole(), row.nextTurnSource(), row.skippedKeys()));
    // The request still says ATTEMPT; the row no longer matches, so nothing is pinned (fail-closed).
    assertThat(routing.pinnedAttemptId(choice)).isEmpty();
    assertThat(routing.pinnedAttemptId(CredentialChoice.system())).isEmpty();
  }

  // Tests: resolve() against choose() (RL10B A4)

  @Test
  void resolveAndChooseSelectTheSameSourceForTheSameInputs() {
    policy(THEN, pin("openai", CODE_AGENT), pin("gemini", CODE_AGENT));
    Key primary = key("openai", 1);
    key("gemini", 2);
    assertThat(routing.resolve(practice(THEN, null)).source()).isEqualTo(usedBy(practice(THEN, "t1")));

    primary.status = StudentAssistantKeyPort.SUSPENDED;
    StudentKeyRouting.Resolution view = routing.resolve(practice(THEN, null));
    assertThat(view.source()).isEqualTo(NextTurnSource.STUDENT_BACKUP).isEqualTo(usedBy(practice(THEN, "t2")));
    assertThat(view.skipped()).isEqualTo(routing.choose(practice(THEN, "t2")).skipped());

    store.forEach(key -> key.status = StudentAssistantKeyPort.SUSPENDED);
    assertThat(routing.resolve(practice(THEN, null)).source()).isEqualTo(NextTurnSource.SYSTEM)
        .isEqualTo(usedBy(practice(THEN, "t3")));
    assertThat(routing.resolve(practice(ONLY, null)).source()).isEqualTo(NextTurnSource.NONE)
        .isEqualTo(usedBy(practice(ONLY, "t4")));
  }

  @Test
  void resolveSkipsTheFunctionGateAndTheAttemptModeByDesignWhileChooseEnforcesThem() {
    policy(THEN, pin("openai", CODE_AGENT));
    key("openai", 1);
    doThrow(FunctionGateException.disabled("code_agent")).when(gate).require(any());

    // The view reports the gate apart (policyService.view), so resolve() does not throw.
    assertThat(routing.resolve(practice(THEN, null)).source()).isEqualTo(NextTurnSource.STUDENT_PRIMARY);
    assertThatThrownBy(() -> routing.choose(practice(THEN, "turn-1"))).isInstanceOf(FunctionGateException.class);

    // The view always asks as PRACTICE; a live turn out of PRACTICE never reads the chain.
    ChoiceRequest assessment = request(Assistance.ASSISTED, "ASSESSMENT", THEN, "turn-2");
    assertThat(routing.choose(assessment).student()).isFalse();
    assertThat(routing.choose(assessment).chainEvaluated()).isFalse();
  }

  // Tests: outcomes of the key

  @Test
  void aProviderRejectionIsMarkedFailingAndAnOutageOnlyRecorded() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);

    StudentKeyException denied = routing.failed(routing.choose(practice(THEN, "turn-1")), denied());
    primary.status = StudentAssistantKeyPort.ACTIVE;
    primary.failures = 0;
    StudentKeyException limited = routing.failed(routing.choose(practice(THEN, "turn-2")),
        provider(ProviderFailureCategory.CAPACITY_LIMITED, 429));
    primary.status = StudentAssistantKeyPort.ACTIVE;
    primary.failures = 0;
    StudentKeyException outage = routing.failed(routing.choose(practice(THEN, "turn-3")),
        outage());

    assertThat(denied.reason()).isEqualTo("STUDENT_KEY_INVALID");
    assertThat(limited.reason()).isEqualTo("STUDENT_KEY_QUOTA");
    assertThat(outage.reason()).isEqualTo("STUDENT_KEY_FAILED");
    verify(keys).markFailing(primary.credential, "STUDENT_KEY_INVALID", NOW);
    verify(keys).markFailing(primary.credential, "STUDENT_KEY_QUOTA", NOW);
    verify(keys).recordFailure(primary.credential, "STUDENT_KEY_FAILED", NOW);
    verify(keys, never()).markFailing(primary.credential, "STUDENT_KEY_FAILED", NOW);
  }

  @Test
  void aSuccessKeepsTheKeyActiveAndStampsItsUse() {
    policy(THEN, pin("openai", CODE_AGENT));
    Key primary = key("openai", 1);

    routing.succeeded(routing.choose(practice(THEN, "turn-1")));

    verify(keys).markActive(primary.credential);
    verify(keys).touchLastUsed(primary.credential, NOW);
  }

  @Test
  void theStrictNoneOfTheCutIsPersistedNowhereButTheErrorOfALaterTurnStillSaysNone() {
    policy(ONLY, pin("openai", CODE_AGENT));
    key("openai", 1).status = StudentAssistantKeyPort.SUSPENDED;

    assertThat(usedBy(practice(ONLY, "turn-1"))).isEqualTo(NextTurnSource.NONE);
    assertThat(usedBy(practice(ONLY, "turn-2"))).isEqualTo(NextTurnSource.NONE);
    assertThat(turns.rows).isEmpty();
  }

  // The turn rows of the unit tests live in memory, with the same rules as the table.
  private static final class FakeTurns implements AssistantTurnCredentialPort {
    final Map<String, TurnCredential> rows = new LinkedHashMap<>();
    final List<String> locks = new ArrayList<>();

    private static String id(UUID attempt, String turn) {
      return ATTEMPT.equals(attempt) ? turn : turn + "@" + attempt;
    }

    @Override
    public void lockTurn(UUID organizationId, UUID studentId, UUID attemptId, String turnId) {
      locks.add(turnId);
    }

    @Override
    public Optional<TurnCredential> find(UUID organizationId, UUID studentId, UUID attemptId, String turnId) {
      return rows.values().stream().filter(row -> attemptId.equals(row.attemptId()) && turnId.equals(row.turnId()))
          .findFirst();
    }

    @Override
    public Optional<TurnCredential> findPrevious(UUID organizationId, UUID studentId, UUID attemptId,
        String currentTurnId) {
      List<TurnCredential> found = rows.values().stream()
          .filter(row -> attemptId.equals(row.attemptId()) && !currentTurnId.equals(row.turnId())).toList();
      return found.isEmpty() ? Optional.empty() : Optional.of(found.getLast());
    }

    @Override
    public boolean recordNextTurnSource(UUID organizationId, UUID studentId, UUID attemptId, String turnId,
        String nextTurnSource) {
      TurnCredential row = find(organizationId, studentId, attemptId, turnId).orElse(null);
      if (row == null) {
        return false;
      }
      rows.put(id(attemptId, turnId), new TurnCredential(row.organizationId(), row.turnId(), row.studentId(), row.courseId(),
          row.credentialScope(), row.credentialId(), row.provider(), row.modelId(), row.deploymentId(),
          row.createdAt(), row.attemptId(), row.secretVersion(), row.keyRole(), nextTurnSource, row.skippedKeys()));
      return true;
    }

    @Override
    public boolean insertIfAbsent(TurnCredential turn) {
      if (find(turn.organizationId(), turn.studentId(), turn.attemptId(), turn.turnId()).isPresent()) {
        return false;
      }
      rows.put(id(turn.attemptId(), turn.turnId()), turn);
      return true;
    }
  }
}
