package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.AvailableModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentAssistantKeyPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.ModelChoice;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Varios modelos del mismo proveedor y función en la política del curso. */
class CourseStudentKeyModelsServiceTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final String OPENAI = "openai";
  private static final String CODE_AGENT = CourseStudentKeyPolicyPort.CODE_AGENT;
  private static final String TUTOR = CourseStudentKeyPolicyPort.TUTOR;

  private final CourseStudentKeyPolicyPort policies = mock(CourseStudentKeyPolicyPort.class);
  private final StudentAssistantKeyPort keys = mock(StudentAssistantKeyPort.class);
  private final StudentKeyCatalog catalog = mock(StudentKeyCatalog.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final CourseRosterPort roster = mock(CourseRosterPort.class);
  private final FunctionGate gate = mock(FunctionGate.class);
  private final CourseStudentKeyPolicyService service = new CourseStudentKeyPolicyService(policies, keys, catalog,
      organizations, Clock.fixed(Instant.parse("2026-11-14T12:00:00Z"), ZoneOffset.UTC), roster,
      new StudentKeyAvailability(gate, StudentKeySettingsFixtures.allOn()));

  private final UUID first = UUID.randomUUID();
  private final UUID second = UUID.randomUUID();
  private final UUID tutor = UUID.randomUUID();

  @BeforeEach
  void wire() {
    when(organizations.requireOrganizationId()).thenReturn(ORGANIZATION);
    when(catalog.admittedIds(ORGANIZATION, List.of(COURSE))).thenReturn(List.of(OPENAI));
    when(catalog.find(ORGANIZATION, OPENAI, List.of(COURSE))).thenReturn(Optional.of(provider()));
    when(policies.find(ORGANIZATION, COURSE)).thenReturn(Optional.empty());
    when(gate.inspect(any())).thenReturn(new FunctionGate.Decision(FunctionGate.Reason.ALLOWED));
    when(policies.availableModels(ORGANIZATION, COURSE, List.of(OPENAI))).thenReturn(List.of(
        new AvailableModel(OPENAI, first, "model-a", "model-a", "OpenAI"),
        new AvailableModel(OPENAI, second, "model-b", "model-b", "OpenAI"),
        new AvailableModel(OPENAI, tutor, "model-t", "model-t", "OpenAI")));
    when(policies.availableByFunction(ORGANIZATION, COURSE, List.of(OPENAI))).thenReturn(List.of(
        new FunctionModel(OPENAI, CODE_AGENT, first, "model-a", "model-a", "OpenAI", RetentionClass.FORCED_NO_STORE, false),
        new FunctionModel(OPENAI, CODE_AGENT, second, "model-b", "model-b", "OpenAI", RetentionClass.FORCED_NO_STORE, false),
        new FunctionModel(OPENAI, TUTOR, tutor, "model-t", "model-t", "OpenAI", RetentionClass.FORCED_NO_STORE, false)));
  }

  @Test
  void keepsEveryModelOfTheSameProviderAndFunctionInListOrder() {
    service.replace(COURSE, new Change("STUDENT_ONLY", null, List.of(
        new ModelChoice(OPENAI, CODE_AGENT, first),
        new ModelChoice(OPENAI, CODE_AGENT, second))), ACTOR);

    ArgumentCaptor<Policy> saved = ArgumentCaptor.forClass(Policy.class);
    verify(policies).save(saved.capture());
    assertThat(saved.getValue().pins()).extracting(pin -> pin.deploymentId())
        .containsExactly(first, second);
  }

  @Test
  void theCatalogLockIsTakenBeforeReadingWhatCanBePinnedAndHeldUntilSaving() {
    service.replace(COURSE, new Change("STUDENT_ONLY", null, List.of(
        new ModelChoice(OPENAI, CODE_AGENT, first))), ACTOR);

    var order = org.mockito.Mockito.inOrder(policies);
    order.verify(policies).lockCatalog(ORGANIZATION);
    order.verify(policies).availableModels(any(), any(), any());
    order.verify(policies).save(any());
  }

  @Test
  void theSameDeploymentTwiceIsUnprocessable() {
    assertThatThrownBy(() -> service.replace(COURSE, new Change("STUDENT_ONLY", null, List.of(
        new ModelChoice(OPENAI, CODE_AGENT, first),
        new ModelChoice(OPENAI, TUTOR, first))), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.httpStatus()).isEqualTo(422));
    verify(policies, never()).save(any());
  }

  @Test
  void aModelThatTheAdminDidNotEnableForTheFunctionIsRejected() {
    when(policies.availableByFunction(ORGANIZATION, COURSE, List.of(OPENAI))).thenReturn(List.of(
        new FunctionModel(OPENAI, CODE_AGENT, first, "model-a", "model-a", "OpenAI", RetentionClass.FORCED_NO_STORE, false)));

    assertThatThrownBy(() -> service.replace(COURSE, new Change("STUDENT_ONLY", null, List.of(
        new ModelChoice(OPENAI, CODE_AGENT, second))), ACTOR))
        .isInstanceOfSatisfying(CodedException.class,
            failure -> assertThat(failure.httpStatus()).isEqualTo(422));
    verify(policies, never()).save(any());
  }

  private static StudentKeyProvider provider() {
    return new StudentKeyProvider(OPENAI, "OpenAI", "openai-compatible", Map.of(), "sk-", 20, 256,
        List.of("api.openai.com"), RetentionClass.FORCED_NO_STORE, "MODELS", null);
  }
}
