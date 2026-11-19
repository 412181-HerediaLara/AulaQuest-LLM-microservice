package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RubricAuthoringPermissions;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationDraftReviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationDraftReviewService.DraftRef;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.CalibrationDraftReviewService.Saved;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Cables de la edición del borrador: identidad con su traza, el cuerpo hacia el servicio y el 422 por campo. */
class CalibrationDraftReviewControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DRAFT = UUID.randomUUID();
  private static final UUID CASE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);
  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final RubricAuthoringPermissions permissions = mock(RubricAuthoringPermissions.class);
  private final CalibrationDraftReviewService review = mock(CalibrationDraftReviewService.class);
  private final CalibrationDraftReviewController controller =
      new CalibrationDraftReviewController(auth, courses, permissions, review);

  private static HttpServletRequest http(String requestId, String traceparent) {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getHeader("X-Request-Id")).thenReturn(requestId);
    when(request.getHeader("traceparent")).thenReturn(traceparent);
    return request;
  }

  CalibrationDraftReviewControllerTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
  }

  @Test
  void savingTheRubricChecksThePermissionsAndAnswersTheNewRevisionWithItsWarnings() {
    var dimensions = NODES.arrayNode();
    when(review.saveRubric(any(), any(), any()))
        .thenReturn(new Saved(7, List.of(new BundleViolation("/dimensions", "W", "aviso"))));

    var response = controller.saveRubric(COURSE, DRAFT, http("req-1", "00-trace-01"),
        new CalibrationDraftReviewController.RubricRequest(6, dimensions));

    assertThat(response.revision()).isEqualTo(7);
    assertThat(response.warnings()).singleElement().satisfies(w -> assertThat(w.code()).isEqualTo("W"));
    verify(permissions).requireRubricAndGoldenSetWrite();
    verify(courses).requireCourseMutation(COURSE, ACTOR);
    verify(review).saveRubric(new DraftRef(COURSE, DRAFT, 6), dimensions,
        new CallerIdentity("bff", ACTOR.delegatedUserId(), "req-1", "00-trace-01", true));
  }

  @Test
  void savingACaseSendsTheThreePartsToTheService() {
    when(review.saveCase(any(), any(), any(), any())).thenReturn(new Saved(3, List.of()));

    var response = controller.saveCase(COURSE, DRAFT, CASE, http("req-2", null),
        new CalibrationDraftReviewController.CaseRequest(2, NODES.arrayNode(), NODES.objectNode(), NODES.objectNode()));

    assertThat(response.revision()).isEqualTo(3);
    assertThat(response.warnings()).isEmpty();
  }

  @Test
  void aSaveWithoutRequestIdIsRejectedBeforeTouchingTheDraft() {
    assertThatThrownBy(() -> controller.saveRubric(COURSE, DRAFT, http(null, null),
        new CalibrationDraftReviewController.RubricRequest(1, NODES.arrayNode())))
        .isInstanceOf(CodedException.class);
    verifyNoInteractions(review);
  }

  @Test
  void anInvalidSaveIsTheSame422WithOneErrorPerFieldAsTheBundle() {
    var invalid = new InvalidRubricBundleException(InvalidRubricBundleException.INVALID,
        List.of(new BundleViolation("/transcript/0/content", "REQUIRED", "Falta")));
    when(review.saveRubric(any(), any(), any())).thenThrow(invalid);
    when(review.saveCase(any(), any(), any(), any())).thenThrow(invalid);

    assertThatThrownBy(() -> controller.saveRubric(COURSE, DRAFT, http("req-3", null),
        new CalibrationDraftReviewController.RubricRequest(1, NODES.arrayNode())))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.saveCase(COURSE, DRAFT, CASE, http("req-2", null),
        new CalibrationDraftReviewController.CaseRequest(1, null, null, null)))
        .isInstanceOf(CodedException.class);
  }
}
