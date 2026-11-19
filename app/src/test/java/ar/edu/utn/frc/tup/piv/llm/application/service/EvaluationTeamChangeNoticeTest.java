package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationTeamChangedEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamChangePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamChangePort.Affected;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelAssignmentCandidatePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelAssignmentCandidatePort.AdminDeployment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.LiveCandidateState;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Cambiar el segundo evaluador o el árbitro no suspende la calibración: avisa a los docentes que el equipo
 * cambió y conviene recalibrar; y al asignar el segundo evaluador de la familia del principal, lo advierte. */
class EvaluationTeamChangeNoticeTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();

  private final EvaluationTeamChangePort affected = mock(EvaluationTeamChangePort.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final EvaluationTeamChangeNotifier notifier =
      new EvaluationTeamChangeNotifier(affected, events, configs, chains);

  private static LiveCandidateState live(String modelId) {
    return new LiveCandidateState(true, "ENABLED", UUID.randomUUID(), "opencode-go", modelId, true, "ACTIVE",
        "opencode-go");
  }

  private CalibrationTeamChangedEvent emitted(ModelFunction function) {
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(eq("llm.events"), eq(COURSE.toString()), eq("CALIBRATION_TEAM_CHANGED"),
        payload.capture(), eq(COURSE));
    var event = (CalibrationTeamChangedEvent) payload.getValue();
    assertThat(event.function()).isEqualTo(function.name());
    return event;
  }

  @Test
  void aGlobalChangeOfBNotifiesEveryCalibratedCourseThatFollowsTheGlobalWithItsChallenges() {
    UUID teacher = UUID.randomUUID();
    when(affected.followingGlobal("evaluator_b"))
        .thenReturn(List.of(new Affected(COURSE, List.of(CHALLENGE), List.of(teacher))));

    int notified = notifier.globalChanged(ModelFunction.EVALUATOR_B, UUID.randomUUID(), UUID.randomUUID());

    assertThat(notified).isEqualTo(1);
    var event = emitted(ModelFunction.EVALUATOR_B);
    assertThat(event.courseId()).isEqualTo(COURSE);
    assertThat(event.challengeIds()).containsExactly(CHALLENGE);
    assertThat(event.teacherIds()).containsExactly(teacher);
  }

  @Test
  void aGlobalChangeOfTheArbiterNotifiesToo() {
    when(affected.followingGlobal("evaluator_arbiter")).thenReturn(List.of(new Affected(COURSE, List.of())));

    assertThat(notifier.globalChanged(ModelFunction.EVALUATOR_ARBITER, null, UUID.randomUUID())).isEqualTo(1);

    emitted(ModelFunction.EVALUATOR_ARBITER);
  }

  @Test
  void theSameModelOrAFunctionOutsideTheTeamNotifiesNobody() {
    UUID model = UUID.randomUUID();

    assertThat(notifier.globalChanged(ModelFunction.EVALUATOR_B, model, model)).isZero();
    assertThat(notifier.globalChanged(ModelFunction.EVALUATOR, UUID.randomUUID(), UUID.randomUUID())).isZero();
    assertThat(notifier.courseChanged(COURSE, ModelFunction.EVALUATOR, UUID.randomUUID(), UUID.randomUUID()))
        .isFalse();
    assertThat(notifier.courseChanged(COURSE, ModelFunction.EVALUATOR_B, model, model)).isFalse();

    verifyNoInteractions(events, affected);
  }

  @Test
  void aCourseChangeNotifiesOnlyIfTheCourseHasAnActiveCalibration() {
    when(affected.forCourse(COURSE)).thenReturn(Optional.of(new Affected(COURSE, List.of(CHALLENGE))));
    UUID other = UUID.randomUUID();
    when(affected.forCourse(other)).thenReturn(Optional.empty());

    assertThat(notifier.courseChanged(other, ModelFunction.EVALUATOR_B, UUID.randomUUID(), UUID.randomUUID()))
        .isFalse();
    verify(events, never()).enqueueForCourse(any(), any(), any(), any(), any());
    assertThat(notifier.courseChanged(COURSE, ModelFunction.EVALUATOR_B, null, UUID.randomUUID())).isTrue();

    emitted(ModelFunction.EVALUATOR_B);
  }

  @Test
  void theFamilyWarningIsOnlyForTheSameLineOfModels() {
    assertThat(EvaluationTeamChangeNotifier.familyWarning("gpt-6-luna", "gpt-oss-120b"))
        .map(AssignmentWarning::code).contains(AssignmentWarning.SAME_FAMILY);
    assertThat(EvaluationTeamChangeNotifier.familyWarning("deepseek-v4.1-flash", "gpt-6-luna")).isEmpty();
    assertThat(EvaluationTeamChangeNotifier.familyWarning(null, "gpt-6-luna")).isEmpty();
  }

  @Test
  void assigningTheGlobalBWarnsWithoutBlockingAndNotifiesTheCalibratedCourses() {
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var service = new ModelAssignmentService(configs, candidates, chains,
        key -> true, mock(CourseEvaluatorNoticePort.class));
    service.setTeamChanges(notifier);
    UUID evaluator = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    UUID previous = UUID.randomUUID();
    when(configs.findDeploymentId(ModelFunction.EVALUATOR)).thenReturn(Optional.of(evaluator));
    when(configs.findDeploymentId(ModelFunction.EVALUATOR_B)).thenReturn(Optional.of(previous));
    when(chains.readLive(evaluator)).thenReturn(live("gpt-6-luna"));
    when(chains.readLive(next)).thenReturn(live("gpt-oss-120b"));
    when(candidates.lockDeployments(List.of(next))).thenReturn(List.of(new AdminDeployment(next, "ENABLED",
        UUID.randomUUID(), "opencode-go", "ACTIVE", "opencode-go", null, null, "chat")));
    when(affected.followingGlobal("evaluator_b")).thenReturn(List.of(new Affected(COURSE, List.of())));

    var outcome = service.replaceSingle(ModelFunction.EVALUATOR_B, next,
        new CallerIdentity("admin", UUID.randomUUID(), null, null));

    assertThat(outcome.warning().code()).isEqualTo(AssignmentWarning.SAME_FAMILY);
    verify(configs).upsert(eq(ModelFunction.EVALUATOR_B), eq(next), any());
    emitted(ModelFunction.EVALUATOR_B);
  }

  @Test
  void assigningTheGlobalBOfAnotherFamilyDoesNotWarnButStillNotifies() {
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var service = new ModelAssignmentService(configs, candidates, chains,
        key -> true, mock(CourseEvaluatorNoticePort.class));
    service.setTeamChanges(notifier);
    UUID evaluator = UUID.randomUUID();
    UUID next = UUID.randomUUID();
    when(configs.findDeploymentId(ModelFunction.EVALUATOR)).thenReturn(Optional.of(evaluator));
    when(chains.readLive(evaluator)).thenReturn(live("deepseek-v4.1-flash"));
    when(chains.readLive(next)).thenReturn(live("gpt-6-luna"));
    when(candidates.lockDeployments(List.of(next))).thenReturn(List.of(new AdminDeployment(next, "ENABLED",
        UUID.randomUUID(), "opencode-go", "ACTIVE", "opencode-go", null, null, "chat")));
    when(affected.followingGlobal("evaluator_b")).thenReturn(List.of(new Affected(COURSE, List.of())));

    var outcome = service.replaceSingle(ModelFunction.EVALUATOR_B, next,
        new CallerIdentity("admin", UUID.randomUUID(), null, null));

    assertThat(outcome.warning()).isNull();
    emitted(ModelFunction.EVALUATOR_B);
  }

  @Test
  void assigningAnotherFunctionGloballyNeitherWarnsNorNotifiesTheTeam() {
    var candidates = mock(ModelAssignmentCandidatePort.class);
    var service = new ModelAssignmentService(configs, candidates, chains,
        key -> true, mock(CourseEvaluatorNoticePort.class));
    service.setTeamChanges(notifier);
    UUID next = UUID.randomUUID();
    when(candidates.lockDeployments(List.of(next))).thenReturn(List.of(new AdminDeployment(next, "ENABLED",
        UUID.randomUUID(), "opencode-go", "ACTIVE", "opencode-go", null, null, "chat")));

    var outcome = service.replaceSingle(ModelFunction.MODERATOR, next,
        new CallerIdentity("admin", UUID.randomUUID(), null, null));

    assertThat(outcome.warning()).isNull();
    verifyNoInteractions(events);
  }

  @Test
  void aCourseThatAssignsItsOwnBGetsTheFamilyWarningAndItsTeachersTheNotice() {
    var courses = mock(CourseModelAssignmentPort.class);
    var service = new CourseModelAssignmentService(courses, chains, key -> true);
    service.setTeamChanges(notifier);
    UUID evaluator = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    UUID previous = UUID.randomUUID();
    when(courses.find(COURSE, "evaluator")).thenReturn(Optional.of(new Assignment(evaluator, List.of(), "ACTIVE")));
    when(courses.find(COURSE, "evaluator_b")).thenReturn(Optional.of(new Assignment(previous, List.of(), "ACTIVE")));
    when(courses.candidates(List.of(second))).thenReturn(List.of(
        new Candidate(second, true, UUID.randomUUID(), null, "chat", "fake")));
    when(chains.readLive(evaluator)).thenReturn(live("gpt-6-luna"));
    when(chains.readLive(second)).thenReturn(live("gpt-oss-120b"));
    when(affected.forCourse(COURSE)).thenReturn(Optional.of(new Affected(COURSE, List.of(CHALLENGE))));

    var result = service.assignChecked(COURSE, ModelFunction.EVALUATOR_B, List.of(second), UUID.randomUUID());

    assertThat(result.warning().code()).isEqualTo(AssignmentWarning.SAME_FAMILY);
    assertThat(result.view().principal()).isEqualTo(second);
    verify(courses).replace(eq(COURSE), eq("evaluator_b"), any(Assignment.class), any());
    assertThat(emitted(ModelFunction.EVALUATOR_B).challengeIds()).containsExactly(CHALLENGE);
  }

  @Test
  void aCourseThatGoesBackToTheGlobalArbiterNotifiesIfTheModelChanges() {
    var courses = mock(CourseModelAssignmentPort.class);
    var service = new CourseModelAssignmentService(courses, chains, key -> true);
    service.setTeamChanges(notifier);
    UUID own = UUID.randomUUID();
    UUID global = UUID.randomUUID();
    when(courses.find(COURSE, "evaluator_arbiter")).thenReturn(Optional.of(new Assignment(own, List.of(), "ACTIVE")));
    when(courses.delete(COURSE, "evaluator_arbiter")).thenReturn(true);
    when(chains.loadRuntime(ModelFunction.EVALUATOR_ARBITER)).thenReturn(new ModelCandidateChainPort.RuntimeChain(
        ModelFunction.EVALUATOR_ARBITER, true, List.of(new ModelCandidateChainPort.ModelCandidate(0,
            new ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary(global, "fake", "qwen3.8-flash", "1",
                "ENABLED"), UUID.randomUUID()))));
    when(affected.forCourse(COURSE)).thenReturn(Optional.of(new Affected(COURSE, List.of())));

    service.reset(COURSE, ModelFunction.EVALUATOR_ARBITER);

    emitted(ModelFunction.EVALUATOR_ARBITER);
  }
}
