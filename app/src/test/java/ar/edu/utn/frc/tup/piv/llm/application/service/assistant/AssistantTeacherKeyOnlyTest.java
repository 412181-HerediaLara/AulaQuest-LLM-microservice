package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateService;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionModePort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Con el agente de código en "solo key del docente", el paso del alumno
 * entra solo si el curso tiene activada la key de un docente, y entonces no
 * sale ni por la key del alumno ni por una credencial del sistema fijada. */
class AssistantTeacherKeyOnlyTest {
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final AssistantRegistryPort registry = mock(AssistantRegistryPort.class);
  private final TutorIntentClassifier classifier = mock(TutorIntentClassifier.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final FunctionModePort modes = mock(FunctionModePort.class);
  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private FunctionPolicyContext policies;
  private final StudentKeyRouting studentKeys = mock(StudentKeyRouting.class);
  private final AssistantTeacherKeys teacherKeys = mock(AssistantTeacherKeys.class);
  private final UUID org = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("practical-challenge-service", student, "req", "trace", false);

  @BeforeEach
  void setUp() {
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    when(registry.tryConsume(any(), any(), any(), anyInt())).thenReturn(true);
    when(registry.turnFor(any(), anyBoolean())).thenReturn(UUID.randomUUID());
    when(registry.continuesOpenTurn(any())).thenReturn(true);
    when(organizations.organizationId()).thenReturn(Optional.of(org));
    when(classifier.isEnabled()).thenReturn(false);
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    when(studentKeys.choose(any())).thenReturn(StudentKeyRouting.CredentialChoice.system());
    when(models.invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class)))
        .thenReturn(new ModelInvocationResult("ok", "fake", "model", 1, 1));
  }

  private void codeAgentMode(FunctionMode mode) {
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, mode, org, null)));
  }

  private AssistantStepService service() {
    var settings = new AssistantSettings();
    settings.setStepTimeoutMs(Duration.ofSeconds(30).toMillis());
    settings.setMaxBlockLines(10);
    settings.setMaxContextChars(2000);
    settings.setMaxRequestChars(100_000);
    settings.setMaxMessages(20);
    settings.setMaxToolCalls(2);
    settings.setAssistedDailySteps(150);
    settings.setAgentDailySteps(300);
    settings.setSocraticDailySteps(60);
    settings.setMaxOutputTokens(1024);
    var gate = new FunctionGateService(modes, assignments, new OrganizationScopeContext());
    if (policies != null) {
      gate.setPolicyContext(policies);
    }
    var service = new AssistantStepService(models,
        new AssistantStepService.Ports(registry, idempotency, new ObjectMapper()),
        new AssistantStepService.Gates(classifier, null, new AssistantInFlight(), studentKeys, gate), settings,
        organizations, Clock.fixed(Instant.parse("2026-11-18T12:00:00Z"), ZoneOffset.UTC));
    service.setTeacherKeys(teacherKeys);
    return service;
  }

  private AssistantStepService.Command command(Assistance level, String studentKeyMode) {
    return new AssistantStepService.Command(UUID.randomUUID(), level, List.of(ChatMessage.user("hola")), List.of(), null,
        new AssistantStepService.AttemptContext(UUID.randomUUID(), student, course, "PRACTICE", "java", "t-1",
            studentKeyMode), "es");
  }

  @ParameterizedTest
  @ValueSource(strings = {"SYSTEM_ONLY", "STUDENT_THEN_SYSTEM", "STUDENT_ONLY"})
  void withTheTeacherKeyActivatedTheStepGoesThroughThePolicyAndNeverThroughTheStudentKey(String practice) {
    codeAgentMode(FunctionMode.TEACHER_KEY_ONLY);
    when(teacherKeys.activated(ModelFunction.CODE_AGENT, course, student)).thenReturn(true);

    var result = service().step(command(Assistance.AGENT, practice), actor);

    assertThat(result).isNotNull();
    verify(models).invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class));
    verify(studentKeys, never()).choose(any());
  }

  @Test
  void withoutAnActivatedTeacherKeyTheStepIsRefusedBeforeAnyCost() {
    codeAgentMode(FunctionMode.TEACHER_KEY_ONLY);
    when(teacherKeys.activated(ModelFunction.CODE_AGENT, course, student)).thenReturn(false);

    assertThatThrownBy(() -> service().step(command(Assistance.ASSISTED, "STUDENT_THEN_SYSTEM"), actor))
        .isInstanceOfSatisfying(FunctionGateException.class,
            failure -> assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_FUNCTION_TEACHER_KEY_ONLY));
    verify(registry, never()).tryConsume(any(), any(), any(), anyInt());
    verify(models, never()).invokeAssistant(any(), any(), any(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void inOrganizationModeTheTeacherKeyIsNotAskedAndTheStudentKeyRoutingStillChooses() {
    codeAgentMode(FunctionMode.ORGANIZATION);

    service().step(command(Assistance.AGENT, "STUDENT_THEN_SYSTEM"), actor);

    verify(teacherKeys, never()).activated(any(), any(), any());
    verify(studentKeys).choose(any());
  }

  private void courseMode(FunctionMode mode) {
    policies = mock(FunctionPolicyContext.class);
    var policy = mock(FunctionAvailabilityPolicy.class);
    var moderator = mock(FunctionAvailabilityPolicy.class);
    when(policies.policy(org, course, ModelFunction.CODE_AGENT)).thenReturn(policy);
    when(policies.policy(org, course, ModelFunction.MODERATOR)).thenReturn(moderator);
    when(policy.mode()).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.valueOf(mode.name()));
    when(moderator.mode()).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.ORGANIZATION);
  }

  @Test
  void courseTeacherOnlyBypassesStudentKeyWhenOrganizationAllowsIt() {
    codeAgentMode(FunctionMode.ORGANIZATION);
    courseMode(FunctionMode.TEACHER_KEY_ONLY);
    when(teacherKeys.activated(ModelFunction.CODE_AGENT, course, student)).thenReturn(true);
    assertThat(service().step(command(Assistance.AGENT, "STUDENT_THEN_SYSTEM"), actor)).isNotNull();
    verify(studentKeys, never()).choose(any());
    verify(models).invokeAssistant(eq(ModelFunction.CODE_AGENT), any(), any(), any(), nullable(CallerIdentity.class));
  }

  @Test
  void courseOrganizationAllowsStudentWhenOrganizationRequiresTeacherKey() {
    codeAgentMode(FunctionMode.TEACHER_KEY_ONLY);
    courseMode(FunctionMode.ORGANIZATION);
    assertThat(service().step(command(Assistance.AGENT, "STUDENT_THEN_SYSTEM"), actor)).isNotNull();
    verify(studentKeys).choose(any());
    verify(teacherKeys, never()).activated(any(), any(), any());
  }

  @Test
  void anOffFunctionStaysOffEvenWithATeacherKey() {
    codeAgentMode(FunctionMode.OFF);
    when(teacherKeys.activated(any(), any(), any())).thenReturn(true);

    assertThatThrownBy(() -> service().step(command(Assistance.AGENT, "SYSTEM_ONLY"), actor))
        .isInstanceOfSatisfying(FunctionGateException.class,
            failure -> assertThat(failure.code()).isEqualTo(CatalogCodes.LLM_FUNCTION_DISABLED));
  }
}
