package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.CorrectionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionCommand;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAppealService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationCorrectionService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class TeacherReviewControllerTest {
  private final EvaluationAppealService appeals = mock(EvaluationAppealService.class);
  private final EvaluationCorrectionService corrections = mock(EvaluationCorrectionService.class);
  private final GoldenSetAuthorization identity = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final TeacherReviewController controller =
      new TeacherReviewController(appeals, corrections, identity, courses);
  private final UUID course = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("admin-service", teacher, "r", "t");

  @Test
  void listingChecksIdentityThenTeacherThenQueries() {
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    when(appeals.list(course, "OPEN", 1, 5)).thenReturn(new AppealPage(List.of(), 0, 1, 5));

    var response = controller.list(course, "OPEN", 1, 5);

    var order = inOrder(identity, courses, appeals);
    order.verify(identity).requirePermittedUserOrService();
    order.verify(courses).requireCourseTeacher(course, actor);
    order.verify(appeals).list(course, "OPEN", 1, 5);
    assertThat(response.items()).isEmpty();
    assertThat(response.page()).isEqualTo(1);
  }

  @Test
  void correctingChecksIdentityThenTeacherThenCorrectsWithTheDelegatedTeacher() {
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    var request = new CorrectionRequest(
        CorrectionOrigin.AUDIT_SAMPLE, CorrectionOutcome.CORRECTED, 90, Map.of("clarity", 90), "motivo");
    var saved = new EvaluationCorrection(
        UUID.randomUUID(),
        new EvaluationCorrection.Target(UUID.randomUUID(), attempt, course, UUID.randomUUID()),
        new EvaluationCorrection.Decision(
            null, teacher, CorrectionOrigin.AUDIT_SAMPLE, CorrectionOutcome.CORRECTED, "motivo"),
        new ScoreSnapshot(70, Map.of("clarity", 70)),
        new ScoreSnapshot(90, Map.of("clarity", 90)),
        Instant.now());
    when(corrections.correct(course, attempt, teacher, request.toCommand())).thenReturn(saved);

    var response = controller.correct(course, attempt, request);

    var order = inOrder(identity, courses, corrections);
    order.verify(identity).requirePermittedUserOrService();
    order.verify(courses).requireCourseMutation(course, actor);
    order.verify(corrections).correct(course, attempt, teacher, request.toCommand());
    assertThat(response.correctionId()).isEqualTo(saved.id());
    assertThat(response.previousScore()).isEqualTo(70);
    assertThat(response.newScore()).isEqualTo(90);
  }

  @Test
  void aHumanTeacherCorrectsWithTheirOwnSessionAndSignsTheCorrection() {
    var human = CallerIdentity.ofUser(teacher, "r", "t");
    when(identity.requirePermittedUserOrService()).thenReturn(human);
    var request = new CorrectionRequest(CorrectionOrigin.LOW_CONFIDENCE, CorrectionOutcome.UPHELD, null, null, "ok");
    var saved = new EvaluationCorrection(
        UUID.randomUUID(),
        new EvaluationCorrection.Target(UUID.randomUUID(), attempt, course, UUID.randomUUID()),
        new EvaluationCorrection.Decision(
            null, teacher, CorrectionOrigin.LOW_CONFIDENCE, CorrectionOutcome.UPHELD, "ok"),
        new ScoreSnapshot(70, Map.of("clarity", 70)),
        new ScoreSnapshot(70, Map.of("clarity", 70)),
        Instant.now());
    when(corrections.correct(course, attempt, teacher, request.toCommand())).thenReturn(saved);

    var response = controller.correct(course, attempt, request);

    var order = inOrder(identity, courses, corrections);
    order.verify(identity).requirePermittedUserOrService();
    order.verify(courses).requireCourseMutation(course, human);
    order.verify(corrections).correct(course, attempt, teacher, request.toCommand());
    assertThat(response.correctionId()).isEqualTo(saved.id());
  }

  @Test
  void aNonTeacherIsRejectedBeforeAnythingIsLookedUp() {
    when(identity.requirePermittedUserOrService()).thenReturn(actor);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
        .when(courses).requireCourseMutation(course, actor);
    doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN))
        .when(courses).requireCourseTeacher(course, actor);
    var request = new CorrectionRequest(CorrectionOrigin.APPEAL, CorrectionOutcome.UPHELD, null, null, "m");

    assertThatThrownBy(() -> controller.correct(course, attempt, request))
        .isInstanceOfSatisfying(ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    assertThatThrownBy(() -> controller.list(course, null, 0, 20))
        .isInstanceOf(ResponseStatusException.class);
    verifyNoInteractions(appeals, corrections);
  }

  @Test
  void theRequestWithoutScoreNorDimensionsHasNoProposal() {
    var request = new CorrectionRequest(CorrectionOrigin.APPEAL, CorrectionOutcome.UPHELD, null, null, "m");

    CorrectionCommand command = request.toCommand();

    assertThat(command.proposed()).isNull();
    assertThat(command.origin()).isEqualTo(CorrectionOrigin.APPEAL);
  }
}
