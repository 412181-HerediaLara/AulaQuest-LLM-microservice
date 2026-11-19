package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FunctionGateServiceTest {
  private final FunctionModePort modes = mock(FunctionModePort.class);
  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private final FunctionGateService gate = new FunctionGateService(modes, assignments, new OrganizationScopeContext());
  private final UUID org = UUID.randomUUID();

  @Test
  void decisionsEnforceModesAndModerator() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    assertEquals(FunctionGate.Reason.ALLOWED, decision());
    when(modes.find(org, ModelFunction.TUTOR)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.TUTOR, FunctionMode.OFF, org, null)));
    assertEquals(FunctionGate.Reason.FUNCTION_DISABLED, decision());
    when(modes.find(org, ModelFunction.TUTOR)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, decision());
    when(modes.find(org, ModelFunction.TUTOR)).thenReturn(Optional.empty());
    when(assignments.findConfiguration(ModelFunction.MODERATOR, null)).thenReturn(Optional.empty());
    assertEquals(FunctionGate.Reason.MODERATOR_UNAVAILABLE, decision());
  }

  @Test
  void bothTutorProfilesDependOnModerator() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    for (ModelFunction function : List.of(ModelFunction.TUTOR, ModelFunction.CODE_AGENT)) {
      var request = new FunctionGate.Request(function, org, null,
          AiCallDomain.ASSISTANT, FunctionGate.Source.STUDENT);
      assertEquals(FunctionGate.Reason.MODERATOR_UNAVAILABLE, gate.inspect(request).reason());
      when(modes.find(org, ModelFunction.MODERATOR)).thenReturn(Optional.of(
          new FunctionModePort.Entry(ModelFunction.MODERATOR, FunctionMode.OFF, org, null)));
      assertEquals(FunctionGate.Reason.MODERATOR_UNAVAILABLE, gate.inspect(request).reason());
      when(modes.find(org, ModelFunction.MODERATOR)).thenReturn(Optional.empty());
    }
  }
  @Test
  void unconfiguredFunctionsAreNeverGated() {
    var unconfigured = new FunctionGate.Request(ModelFunction.EVALUATOR, null, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM);
    assertEquals(FunctionGate.Reason.ALLOWED, gate.inspect(unconfigured).reason());
  }

  @Test
  void withoutAnOrganizationTheGateFailsClosed() {
    var tutor = new FunctionGate.Request(ModelFunction.TUTOR, null, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.STUDENT);
    assertEquals(FunctionGate.Reason.MODERATOR_UNAVAILABLE, gate.inspect(tutor).reason());
    var moderator = new FunctionGate.Request(ModelFunction.MODERATOR, null, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM);
    assertEquals(FunctionGate.Reason.FUNCTION_DISABLED, gate.inspect(moderator).reason());
    assertThrows(FunctionGateException.class, () -> gate.require(tutor));
  }

  @Test
  void withoutModeRowsAnAssignedFunctionIsAllowed() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    for (ModelFunction function : List.of(ModelFunction.TUTOR, ModelFunction.CODE_AGENT, ModelFunction.MODERATOR)) {
      assertEquals(FunctionGate.Reason.ALLOWED, gate.inspect(new FunctionGate.Request(function, org, null,
          AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM)).reason());
    }
  }

  @Test
  void teacherKeyOnlyAdmitsOnlyTeacherCallsOutsideTheAssistant() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(modes.find(org, ModelFunction.TUTOR)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    assertEquals(FunctionGate.Reason.ALLOWED, gate.inspect(new FunctionGate.Request(ModelFunction.TUTOR, org, null,
        AiCallDomain.TUTOR, FunctionGate.Source.TEACHER)).reason());
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, gate.inspect(new FunctionGate.Request(
        ModelFunction.TUTOR, org, null, AiCallDomain.ASSISTANT, FunctionGate.Source.TEACHER)).reason());
    var student = new FunctionGate.Request(ModelFunction.TUTOR, org, null,
        AiCallDomain.TUTOR, FunctionGate.Source.STUDENT);
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, gate.inspect(student).reason());
    assertEquals("tutor", assertThrows(FunctionGateException.class, () -> gate.require(student)).function());
  }

  @Test
  void teacherKeyOnlyStillClosesTheTutorInTheAssistantForEverySource() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(modes.find(org, ModelFunction.TUTOR)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    for (FunctionGate.Source source : FunctionGate.Source.values()) {
      var request = new FunctionGate.Request(ModelFunction.TUTOR, org, null, AiCallDomain.ASSISTANT, source);
      assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, gate.inspect(request).reason());
    }
  }

  @Test
  void teacherKeyOnlyLetsTheCodeAgentAnswerWithTheStudentOrTheTeacherKey() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    var personalKeys = mock(PersonalKeyRouting.class);
    when(personalKeys.resolve(any(), any())).thenReturn(Optional.of(mock(ModelCandidate.class)));
    gate.setPersonalKeys(personalKeys);
    assertEquals(FunctionGate.Reason.ALLOWED, inspectCodeAgent(FunctionGate.Source.STUDENT));
    assertEquals(FunctionGate.Reason.ALLOWED, inspectCodeAgent(FunctionGate.Source.TEACHER));
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, inspectCodeAgent(FunctionGate.Source.SYSTEM));
  }

  @Test
  void underTeacherKeyOnlyWithoutPersonalKeysWiredTheOrganizationRouteDecides() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    // Sin claves personales cableadas decide la organización, como en la invocación.
    assertEquals(FunctionGate.Reason.ALLOWED, inspectCodeAgent(FunctionGate.Source.TEACHER));
    when(assignments.findConfiguration(ModelFunction.CODE_AGENT, null)).thenReturn(Optional.empty());
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, inspectCodeAgent(FunctionGate.Source.TEACHER));
    // La key del alumno se comprueba aparte, al elegir la del turno.
    assertEquals(FunctionGate.Reason.ALLOWED, inspectCodeAgent(FunctionGate.Source.STUDENT));
  }

  @Test
  void underTeacherKeyOnlyTheCodeAgentStillNeedsItsModeratorAndOffStillCuts() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    when(assignments.findConfiguration(ModelFunction.MODERATOR, null)).thenReturn(Optional.empty());
    var personalKeys = mock(PersonalKeyRouting.class);
    when(personalKeys.resolve(any(), any())).thenReturn(Optional.of(mock(ModelCandidate.class)));
    gate.setPersonalKeys(personalKeys);
    assertEquals(FunctionGate.Reason.MODERATOR_UNAVAILABLE, inspectCodeAgent(FunctionGate.Source.TEACHER));
    assertEquals(FunctionGate.Reason.MODERATOR_UNAVAILABLE, inspectCodeAgent(FunctionGate.Source.STUDENT));
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, FunctionMode.OFF, org, null)));
    for (FunctionGate.Source source : FunctionGate.Source.values()) {
      assertEquals(FunctionGate.Reason.FUNCTION_DISABLED, inspectCodeAgent(source));
    }
  }

  @Test
  void theTeacherRouteIsAskedOfTheSameChainTheInvocationUses() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    var personalKeys = mock(PersonalKeyRouting.class);
    when(personalKeys.resolve(any(), any())).thenReturn(Optional.empty());
    gate.setPersonalKeys(personalKeys);
    var chains = mock(ModelCandidateChainPort.class);
    gate.setChains(chains);
    // The course chain is off: the flat assignment that still serves does not admit the step.
    when(chains.loadRuntime(any(), any())).thenReturn(
        new ModelCandidateChainPort.RuntimeChain(ModelFunction.CODE_AGENT, false, List.of()));
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, inspectCodeAgent(FunctionGate.Source.TEACHER));
    var course = new FunctionGate.Request(ModelFunction.CODE_AGENT, org, UUID.randomUUID(),
        AiCallDomain.ASSISTANT, FunctionGate.Source.TEACHER);
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, gate.inspect(course).reason());
    // Without a course chain the global one rules; the flat assignment is not read.
    when(assignments.findConfiguration(ModelFunction.CODE_AGENT, null)).thenReturn(Optional.empty());
    when(assignments.findConfiguration(ModelFunction.CODE_AGENT, course.courseCohortId()))
        .thenReturn(Optional.empty());
    when(chains.loadRuntime(any(), any())).thenReturn(null);
    when(chains.loadRuntime(ModelFunction.CODE_AGENT)).thenReturn(
        new ModelCandidateChainPort.RuntimeChain(ModelFunction.CODE_AGENT, true, List.of()));
    assertEquals(FunctionGate.Reason.ALLOWED, gate.inspect(course).reason());
  }

  private FunctionGate.Reason inspectCodeAgent(FunctionGate.Source source) {
    return gate.inspect(new FunctionGate.Request(ModelFunction.CODE_AGENT, org, null,
        AiCallDomain.ASSISTANT, source)).reason();
  }

  @Test
  void aSystemCallWithoutItsOwnModelIsReportedAndRequireDoesNotThrow() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(assignments.findConfiguration(ModelFunction.MODERATOR, null)).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    when(assignments.findConfiguration(ModelFunction.TUTOR, null)).thenReturn(Optional.empty());
    var request = new FunctionGate.Request(ModelFunction.TUTOR, org, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM);
    assertEquals(FunctionGate.Reason.NO_MODEL_ASSIGNED, gate.inspect(request).reason());
    gate.require(request);
  }

  @Test
  void requireRaisesModeratorUnavailable() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(assignments.findConfiguration(any(), any())).thenReturn(Optional.empty());
    var request = new FunctionGate.Request(ModelFunction.TUTOR, org, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.STUDENT);
    assertEquals("tutor", assertThrows(FunctionGateException.class, () -> gate.require(request)).function());
  }

  @Test
  void requireThrowsTypedCodes() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, FunctionMode.OFF, org, null)));
    var request = new FunctionGate.Request(ModelFunction.CODE_AGENT, org, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.STUDENT);
    var thrown = assertThrows(FunctionGateException.class,
        () -> gate.require(request));
    assertEquals("code_agent", thrown.function());
  }
  @Test
  void courseModesOverrideOrganizationAndAlsoApplyToModerator() {
    var context = mock(FunctionPolicyContext.class);
    var course = UUID.randomUUID();
    var service = new FunctionGateService(modes, assignments, new OrganizationScopeContext());
    service.setPolicyContext(context);
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    var policy = mock(FunctionAvailabilityPolicy.class);
    var moderator = mock(FunctionAvailabilityPolicy.class);
    when(context.policy(org, course, ModelFunction.CODE_AGENT)).thenReturn(policy);
    when(context.policy(org, course, ModelFunction.MODERATOR)).thenReturn(moderator);
    when(moderator.mode()).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.ORGANIZATION);
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, FunctionMode.ORGANIZATION, org, null)));
    when(policy.mode()).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.TEACHER_KEY_ONLY);
    for (var source : FunctionGate.Source.values()) {
      var request = new FunctionGate.Request(ModelFunction.CODE_AGENT, org, course, AiCallDomain.ASSISTANT, source);
      // Asistente en TEACHER_KEY_ONLY (ADR-032): alumno o docente, nunca la plataforma.
      assertEquals(source == FunctionGate.Source.SYSTEM ? FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY
          : FunctionGate.Reason.ALLOWED, service.inspect(request).reason());
    }
    when(modes.find(org, ModelFunction.CODE_AGENT)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    when(policy.mode()).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.ORGANIZATION);
    var system = new FunctionGate.Request(ModelFunction.CODE_AGENT, org, course,
        AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM);
    assertEquals(FunctionGate.Reason.ALLOWED, service.inspect(system).reason());
    when(moderator.mode()).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.OFF);
    assertEquals(FunctionGate.Reason.MODERATOR_UNAVAILABLE, service.inspect(system).reason());
    when(policy.mode()).thenReturn(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.OFF);
    assertEquals(FunctionGate.Reason.FUNCTION_DISABLED, service.inspect(system).reason());
    var noCourse = new FunctionGate.Request(ModelFunction.CODE_AGENT, org, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.SYSTEM);
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, service.inspect(noCourse).reason());
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, gate.inspect(system).reason());
  }

  private FunctionGate.Reason decision() {
    return gate.inspect(new FunctionGate.Request(ModelFunction.TUTOR, org, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.STUDENT)).reason();
  }
}
