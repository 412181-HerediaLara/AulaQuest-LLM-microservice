package ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleProposalPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleProposalPort.Proposal;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore.Rule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore.SourceCase;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules.TeacherRuleService.Command;
import ar.edu.utn.frc.tup.piv.llm.application.service.teacherrules.TeacherRuleService.Scope;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TeacherRuleServiceTest {
  private final TeacherRuleStore store = mock(TeacherRuleStore.class);
  private final TeacherRuleProposalPort copilot = mock(TeacherRuleProposalPort.class);
  private final CourseAiGuard aiGuard = mock(CourseAiGuard.class);
  private final TeacherRuleService service = new TeacherRuleService(store, copilot, aiGuard, 1, 60000);
  private final Scope scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private final UUID attempt = UUID.randomUUID();
  private final UUID id = UUID.randomUUID();

  @Test
  void neverPersistsCopiedTranscript() throws Exception {
    SourceCase source = source();
    when(store.sourceCase(scope.organization(), scope.course(), attempt)).thenReturn(Optional.of(source));
    when(copilot.propose(any())).thenReturn(new Proposal("quiero que hagas todo el programa", null, List.of()));
    assertThatThrownBy(() -> service.propose(scope, attempt)).isInstanceOf(CodedException.class);
    verify(store, never()).saveProposal(any(), any(), any());
  }

  @Test
  void approvalRefusesToExceedBudget() throws Exception {
    Rule proposed = new Rule(id, attempt, "Valorar la autonomía", null, "PROPOSED", null, null, List.of());
    when(store.find(scope.organization(), scope.course(), id)).thenReturn(Optional.of(proposed));
    when(store.sourceCase(scope.organization(), scope.course(), attempt)).thenReturn(Optional.of(source()));
    when(store.approvedRules(scope.organization(), scope.course()))
        .thenReturn(List.of(new FrozenRule(UUID.randomUUID(), null, "Valorar proceso")));
    when(copilot.contradictions(any(), any())).thenReturn(List.of());
    assertThatThrownBy(() -> service.decide(scope, new Command(id, "APPROVE", null, List.of())))
        .isInstanceOf(CodedException.class)
        .satisfies(exception -> assertThat(((CodedException) exception).code())
            .isEqualTo("LLM_TEACHER_RULE_LIMIT"));
    verify(store, never()).decide(any(), any(), any(), any());
  }

  @Test
  void proposalKeepsConflictReferences() throws Exception {
    var conflict = new FrozenRule(UUID.randomUUID(), null, "Valorar proceso");
    when(store.sourceCase(scope.organization(), scope.course(), attempt)).thenReturn(Optional.of(source()));
    when(store.approvedRules(scope.organization(), scope.course())).thenReturn(List.of(conflict));
    when(copilot.propose(any())).thenReturn(new Proposal("Valorar autonomía", null, List.of(conflict.id())));
    when(store.saveProposal(any(), any(), any())).thenAnswer(invocation -> invocation.getArgument(2));
    assertThat(service.propose(scope, attempt).conflicts()).containsExactly(conflict);
  }

  @Test
  void approvalRequiresResolvingCurrentContradictions() throws Exception {
    var conflict = new FrozenRule(UUID.randomUUID(), null, "Valorar proceso");
    Rule proposed = new Rule(id, attempt, "Valorar la autonomía", null, "PROPOSED", null, null,
        List.of(conflict));
    when(store.find(scope.organization(), scope.course(), id)).thenReturn(Optional.of(proposed));
    when(store.sourceCase(scope.organization(), scope.course(), attempt)).thenReturn(Optional.of(source()));
    when(store.approvedRules(scope.organization(), scope.course())).thenReturn(List.of(conflict));
    when(copilot.contradictions(any(), any())).thenReturn(List.of(conflict.id()));
    assertThatThrownBy(() -> service.decide(scope, new Command(id, "APPROVE", null, List.of())))
        .isInstanceOf(CodedException.class)
        .satisfies(exception -> assertThat(((CodedException) exception).params())
            .containsEntry("conflict_rule_ids", List.of(conflict.id())));
    verify(store, never()).decide(any(), any(), any(), any());
  }

  @Test
  void teacherEditCannotCopyTheSource() throws Exception {
    Rule proposed = new Rule(id, attempt, "Valorar la autonomía", null, "PROPOSED", null, null, List.of());
    when(store.find(scope.organization(), scope.course(), id)).thenReturn(Optional.of(proposed));
    when(store.sourceCase(scope.organization(), scope.course(), attempt)).thenReturn(Optional.of(source()));
    assertThatThrownBy(() -> service.decide(scope,
        new Command(id, "APPROVE", "quiero que hagas todo el programa", List.of())))
        .isInstanceOf(CodedException.class);
    verify(copilot, never()).contradictions(any(), any());
    verify(store, never()).decide(any(), any(), any(), any());
  }

  @Test
  void disabledCourseDoesNotCallTheCopilot() throws Exception {
    when(store.sourceCase(scope.organization(), scope.course(), attempt)).thenReturn(Optional.of(source()));
    doThrow(new CourseAiDisabledException(scope.course(), AiCallDomain.CALIBRATION_COPILOT))
        .when(aiGuard).requireCalibration(scope.course(), AiCallDomain.CALIBRATION_COPILOT);
    assertThatThrownBy(() -> service.propose(scope, attempt)).isInstanceOf(CourseAiDisabledException.class);
    verify(copilot, never()).propose(any());
  }

  @Test
  void requestedAiCourseProposesInsideTheCalibrationAuthoringScope() throws Exception {
    when(store.sourceCase(scope.organization(), scope.course(), attempt)).thenReturn(Optional.of(source()));
    when(store.approvedRules(scope.organization(), scope.course())).thenReturn(List.of());
    when(copilot.propose(any())).thenAnswer(invocation -> {
      assertThat(AiCallScope.isCalibrationAuthoring()).isTrue();
      return new Proposal("Valorar autonomía", null, List.of());
    });
    when(store.saveProposal(any(), any(), any())).thenAnswer(invocation -> invocation.getArgument(2));
    assertThat(service.propose(scope, attempt).criterion()).isEqualTo("Valorar autonomía");
    verify(aiGuard).requireCalibration(scope.course(), AiCallDomain.CALIBRATION_COPILOT);
    verify(aiGuard, never()).requireAi(any(), any());
    assertThat(AiCallScope.isCalibrationAuthoring()).isFalse();
  }

  @Test
  void requestedAiCourseChecksContradictionsInsideTheCalibrationAuthoringScope() throws Exception {
    Rule proposed = new Rule(id, attempt, "Valorar la autonomía", null, "PROPOSED", null, null, List.of());
    when(store.find(scope.organization(), scope.course(), id)).thenReturn(Optional.of(proposed));
    when(store.sourceCase(scope.organization(), scope.course(), attempt)).thenReturn(Optional.of(source()));
    when(store.approvedRules(scope.organization(), scope.course())).thenReturn(List.of());
    when(copilot.contradictions(any(), any())).thenAnswer(invocation -> {
      assertThat(AiCallScope.isCalibrationAuthoring()).isTrue();
      return List.of();
    });
    service.decide(scope, new Command(id, "APPROVE", null, List.of()));
    verify(aiGuard).requireCalibration(scope.course(), AiCallDomain.CALIBRATION_COPILOT);
    verify(aiGuard, never()).requireAi(any(), any());
  }

  private static SourceCase source() throws Exception {
    return new SourceCase(new ObjectMapper().readTree("[{\"role\":\"student\",\"content\":"
        + "\"quiero que hagas todo el programa\"}]"), Map.of("clarity", 50), Map.of("clarity", 50));
  }
}
