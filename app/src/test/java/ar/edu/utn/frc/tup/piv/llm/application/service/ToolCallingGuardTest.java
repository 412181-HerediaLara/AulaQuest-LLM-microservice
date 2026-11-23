package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelAssignmentCandidatePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ToolCallingVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ToolCallingGuardTest {
  private final ToolCallingVerificationPort verifications = mock(ToolCallingVerificationPort.class);
  private final ToolCallingGuard guard = new ToolCallingGuard(verifications);
  private final UUID verified = UUID.randomUUID();
  private final UUID unverified = UUID.randomUUID();

  @Test
  void onlyTheCodeAgentUsesTools() {
    for (ModelFunction function : ModelFunction.values()) {
      assertThat(function.usesTools()).isEqualTo(function == ModelFunction.CODE_AGENT);
    }
  }

  @Test
  void anUnverifiedDeploymentIsRejectedWith409ForTheCodeAgent() {
    when(verifications.unverified(List.of(verified, unverified))).thenReturn(Set.of(unverified));

    assertThatThrownBy(() -> guard.require(ModelFunction.CODE_AGENT, List.of(verified, unverified)))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED,
            HttpStatus.CONFLICT, Map.of("function", "CODE_AGENT", "deploymentIds", List.of(unverified))));
  }

  @Test
  void verifiedDeploymentsAndFunctionsWithoutToolsPass() {
    when(verifications.unverified(List.of(verified))).thenReturn(Set.of());

    assertThatCode(() -> guard.require(ModelFunction.CODE_AGENT, List.of(verified))).doesNotThrowAnyException();
    assertThatCode(() -> guard.require(ModelFunction.TUTOR, List.of(unverified))).doesNotThrowAnyException();
    assertThatCode(() -> guard.require(ModelFunction.AGENT, List.of(unverified))).doesNotThrowAnyException();
  }

  @Test
  void anEmptyChainAndANonToolFunctionNeverQueryTheStore() {
    var untouched = mock(ToolCallingVerificationPort.class);
    var quiet = new ToolCallingGuard(untouched);

    quiet.require(ModelFunction.CODE_AGENT, List.of());
    quiet.require(ModelFunction.EVALUATOR, List.of(unverified));

    verifyNoInteractions(untouched);
  }

  @Test
  void theGlobalAssignmentChecksThePrincipalAndEveryBackup() {
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var configs = mock(FunctionModelAssignmentPort.class);
    var service = new ModelAssignmentService(configs, candidates, mock(ModelCandidateChainPort.class),
        key -> true, mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.class));
    service.setToolCallingGuard(guard);
    UUID backup = UUID.randomUUID();
    var actor = new CallerIdentity("admin", UUID.randomUUID(), null, null);
    var rows = List.of(row(verified), row(backup));
    when(candidates.lockDeployments(org.mockito.ArgumentMatchers.anyList())).thenReturn(rows);
    when(verifications.unverified(anyCollection())).thenReturn(Set.of(backup));

    assertThatThrownBy(() -> service.replaceCandidates(ModelFunction.CODE_AGENT, verified,
        List.of(new ModelAssignmentService.Backup(backup, 1)), actor))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED,
            HttpStatus.CONFLICT, Map.of("function", "CODE_AGENT", "deploymentIds", List.of(backup))));
    org.mockito.Mockito.verify(configs, org.mockito.Mockito.never())
        .upsertPreservingEnabled(ModelFunction.CODE_AGENT, verified, actor);

    when(candidates.lockDeployments(List.of(verified))).thenReturn(List.of(row(verified)));
    when(verifications.unverified(List.of(verified))).thenReturn(Set.of());
    service.replaceSingle(ModelFunction.CODE_AGENT, verified, actor);
    org.mockito.Mockito.verify(configs).upsert(ModelFunction.CODE_AGENT, verified, actor);
  }

  @Test
  void aSingleGlobalCodeAgentIsRejectedWhenUnverifiedButOtherFunctionsAreNot() {
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var configs = mock(FunctionModelAssignmentPort.class);
    var service = new ModelAssignmentService(configs, candidates, mock(ModelCandidateChainPort.class),
        mock(ProviderAvailabilityPort.class),
        mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.class));
    service.setToolCallingGuard(guard);
    var actor = new CallerIdentity("admin", UUID.randomUUID(), null, null);
    when(candidates.lockDeployments(List.of(unverified))).thenReturn(List.of(row(unverified)));
    when(verifications.unverified(List.of(unverified))).thenReturn(Set.of(unverified));

    assertThatThrownBy(() -> service.replaceSingle(ModelFunction.CODE_AGENT, unverified, actor))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED,
            HttpStatus.CONFLICT, Map.of("function", "CODE_AGENT", "deploymentIds", List.of(unverified))));
    service.replaceSingle(ModelFunction.TUTOR, unverified, actor);
    org.mockito.Mockito.verify(configs).upsert(ModelFunction.TUTOR, unverified, actor);
  }

  @Test
  void theCourseAssignmentChecksTheWholeChain() {
    var courses = mock(CourseModelAssignmentPort.class);
    var service = new CourseModelAssignmentService(courses, mock(ModelCandidateChainPort.class), key -> true);
    service.setToolCallingGuard(guard);
    UUID course = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    when(courses.candidates(List.of(unverified))).thenReturn(List.of(
        new Candidate(unverified, true, UUID.randomUUID(), null, "chat", "fake")));
    when(verifications.unverified(List.of(unverified))).thenReturn(Set.of(unverified));

    assertThatThrownBy(() -> service.assign(course, ModelFunction.CODE_AGENT, List.of(unverified), actor))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED,
            HttpStatus.CONFLICT, Map.of("function", "CODE_AGENT", "deploymentIds", List.of(unverified))));
    org.mockito.Mockito.verify(courses, org.mockito.Mockito.never()).replace(
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
  }

  private static ModelAssignmentCandidatePort.AdminDeployment row(UUID id) {
    return new ModelAssignmentCandidatePort.AdminDeployment(id, "ENABLED", UUID.randomUUID(), "fake", "ACTIVE",
        "fake", null, null, "chat");
  }
}
