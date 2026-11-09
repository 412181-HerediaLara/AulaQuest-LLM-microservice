package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.OfferedEvaluatorExpiredException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorNoticePort.Notice;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.annotation.Transactional;

class CourseEvaluatorNoticeServiceTest {
  private final CourseEvaluatorNoticePort notices = mock(CourseEvaluatorNoticePort.class);
  private final CourseModelAssignmentPort assignments = mock(CourseModelAssignmentPort.class);
  private final CalibrationDraftRunPort runs = mock(CalibrationDraftRunPort.class);
  private final CourseEvaluatorNoticeService service =
      new CourseEvaluatorNoticeService(notices, assignments, runs);
  private final UUID course = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("teacher", teacher, null, null);
  private final Notice notice = new Notice(UUID.randomUUID(), course,
      new Model(UUID.randomUUID(), "gpt-a"), new Model(UUID.randomUUID(), "gpt-b"), Instant.now());

  @Test
  void readsThePendingNotice() {
    when(notices.pending(course)).thenReturn(Optional.of(notice));

    assertThat(service.pending(course)).contains(notice);
  }

  @Test
  void keepingClosesTheNoticeAndLeavesTheCourseModelAsItIs() {
    when(notices.pending(course)).thenReturn(Optional.of(notice));
    when(notices.resolve(notice, "KEEP", teacher)).thenReturn(true);

    assertThat(service.decide(course, "KEEP", actor)).isEqualTo(notice);

    verify(notices).resolve(notice, "KEEP", teacher);
    verify(assignments, never()).replace(any(), anyString(), any(), any());
  }

  @Test
  void switchingLeavesTheNewModelPendingOfTheCourseCalibration() {
    when(notices.pending(course)).thenReturn(Optional.of(notice));
    when(notices.resolve(notice, "SWITCH", teacher)).thenReturn(true);
    when(runs.candidates()).thenReturn(List.of(new CalibrationDraftRunPort.Candidate(
        notice.offered().id(), "openai", "OpenAI", "gpt-b", 1)));

    service.decide(course, "SWITCH", actor);

    var assignment = ArgumentCaptor.forClass(CourseModelAssignmentPort.Assignment.class);
    verify(assignments).replace(eq(course), eq("evaluator"), assignment.capture(), eq(teacher));
    assertThat(assignment.getValue().principal()).isEqualTo(notice.offered().id());
    assertThat(assignment.getValue().activationState()).isEqualTo("PENDING_CALIBRATION");
    verify(notices).resolve(notice, "SWITCH", teacher);
  }

  @Test
  void aNoticeAnsweredByAnotherRequestFirstIsNotSwitched() {
    when(notices.pending(course)).thenReturn(Optional.of(notice));
    when(runs.candidates()).thenReturn(List.of(new CalibrationDraftRunPort.Candidate(
        notice.offered().id(), "openai", "OpenAI", "gpt-b", 1)));
    when(notices.resolve(notice, "SWITCH", teacher)).thenReturn(false);

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.decide(course, "SWITCH", actor))
        .isInstanceOf(CodedException.class);

    verify(assignments, never()).replace(any(), anyString(), any(), any());
  }

  @Test
  void aDecisionBasedOnAnOfferTheAdminRefreshedIsNotApplied() {
    // The teacher read A->B; the admin refreshed to A->C, so the closing finds no row.
    when(notices.pending(course)).thenReturn(Optional.of(notice));
    when(runs.candidates()).thenReturn(List.of(new CalibrationDraftRunPort.Candidate(
        notice.offered().id(), "openai", "OpenAI", "gpt-b", 1)));
    when(notices.resolve(notice, "SWITCH", teacher)).thenReturn(false);

    assertThatThrownBy(() -> service.decide(course, "SWITCH", actor))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("CONFLICT"));
    verify(assignments, never()).replace(any(), anyString(), any(), any());
  }

  @Test
  void anExpiryOverARefreshedOfferIsAConflictNotAnExpiredOffer() {
    when(notices.pending(course)).thenReturn(Optional.of(notice));
    when(runs.candidates()).thenReturn(List.of());
    when(notices.resolve(notice, "EXPIRED", teacher)).thenReturn(false);

    assertThatThrownBy(() -> service.decide(course, "SWITCH", actor))
        .isNotInstanceOf(OfferedEvaluatorExpiredException.class)
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("CONFLICT"));
  }

  @Test
  void switchingToAModelThatIsNoLongerACandidateExpiresTheNotice() {
    when(notices.pending(course)).thenReturn(Optional.of(notice));
    when(runs.candidates()).thenReturn(List.of());
    when(notices.resolve(notice, "EXPIRED", teacher)).thenReturn(true);

    assertThatThrownBy(() -> service.decide(course, "SWITCH", actor))
        .isInstanceOfSatisfying(CodedException.class,
            error -> assertThat(error.code()).isEqualTo("LLM_CANDIDATE_NOT_ACTIVATABLE"));
    verify(notices).resolve(notice, "EXPIRED", teacher);
    verify(assignments, never()).replace(any(), anyString(), any(), any());
  }

  @Test
  void withoutAPendingNoticeTheDecisionIsNotFound() {
    assertThatThrownBy(() -> service.decide(course, "KEEP", actor))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void anotherDecisionIsRejectedBeforeReadingTheNotice() {
    for (String decision : new String[] {null, "", "MAYBE"}) {
      assertThatThrownBy(() -> service.decide(course, decision, actor))
          .isInstanceOfSatisfying(CodedException.class,
              error -> assertThat(error.code()).isEqualTo("VALIDATION_ERROR"));
    }
    verify(notices, never()).pending(any());
  }

  @Test
  void onlyTheExpiredOfferKeepsItsClosingWhenTheDecisionFails() throws Exception {
    var transactional = CourseEvaluatorNoticeService.class
        .getMethod("decide", UUID.class, String.class, CallerIdentity.class)
        .getAnnotation(Transactional.class);

    // A failure while pinning the model must roll back the SWITCH claim.
    assertThat(transactional.noRollbackFor()).containsExactly(OfferedEvaluatorExpiredException.class);
  }

  @Test
  void aFailureWhilePinningTheModelIsNotAnExpiredOffer() {
    var failure = new CodedException("CONFLICT", "boom");
    when(notices.pending(course)).thenReturn(Optional.of(notice));
    when(notices.resolve(notice, "SWITCH", teacher)).thenReturn(true);
    when(runs.candidates()).thenReturn(List.of(
        new CalibrationDraftRunPort.Candidate(notice.offered().id(), "p", "c", "gpt-b", 1)));
    org.mockito.Mockito.doThrow(failure).when(assignments).replace(any(), anyString(), any(), any());

    assertThatThrownBy(() -> service.decide(course, "SWITCH", actor))
        .isSameAs(failure)
        .isNotInstanceOf(OfferedEvaluatorExpiredException.class);
  }
}
