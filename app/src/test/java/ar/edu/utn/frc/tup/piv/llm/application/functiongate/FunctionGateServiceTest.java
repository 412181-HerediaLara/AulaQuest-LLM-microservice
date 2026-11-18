package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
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
  private final FunctionGate gate = new FunctionGateService(modes, assignments, new OrganizationScopeContext());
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
  void teacherKeyOnlyAdmitsOnlyTeacherCallsInEveryDomain() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(modes.find(org, ModelFunction.TUTOR)).thenReturn(Optional.of(
        new FunctionModePort.Entry(ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, org, null)));
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    assertEquals(FunctionGate.Reason.ALLOWED, gate.inspect(new FunctionGate.Request(ModelFunction.TUTOR, org, null,
        AiCallDomain.TUTOR, FunctionGate.Source.TEACHER)).reason());
    assertEquals(FunctionGate.Reason.ALLOWED, gate.inspect(new FunctionGate.Request(
        ModelFunction.TUTOR, org, null, AiCallDomain.ASSISTANT, FunctionGate.Source.TEACHER)).reason());
    var student = new FunctionGate.Request(ModelFunction.TUTOR, org, null,
        AiCallDomain.TUTOR, FunctionGate.Source.STUDENT);
    assertEquals(FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, gate.inspect(student).reason());
    assertEquals("tutor", assertThrows(FunctionGateException.class, () -> gate.require(student)).function());
  }

  @Test
  void teacherOnlyGateLetsOnlyTheTeacherKeyIntoBothAssistantFunctions() {
    when(modes.find(any(), any())).thenReturn(Optional.empty());
    when(assignments.findConfiguration(any(), any())).thenReturn(
        Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    for (ModelFunction function : List.of(ModelFunction.TUTOR, ModelFunction.CODE_AGENT)) {
      when(modes.find(org, function)).thenReturn(Optional.of(
          new FunctionModePort.Entry(function, FunctionMode.TEACHER_KEY_ONLY, org, null)));
      for (FunctionGate.Source source : FunctionGate.Source.values()) {
        var request = new FunctionGate.Request(function, org, null, AiCallDomain.ASSISTANT, source);
        assertEquals(source == FunctionGate.Source.TEACHER ? FunctionGate.Reason.ALLOWED
            : FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY, gate.inspect(request).reason());
      }
    }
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
  private FunctionGate.Reason decision() {
    return gate.inspect(new FunctionGate.Request(ModelFunction.TUTOR, org, null,
        AiCallDomain.ASSISTANT, FunctionGate.Source.STUDENT)).reason();
  }
}
