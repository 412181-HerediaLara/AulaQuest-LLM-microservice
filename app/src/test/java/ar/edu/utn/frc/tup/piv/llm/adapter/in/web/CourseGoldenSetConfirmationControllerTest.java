package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures.bundle;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.authz.PermissionDeniedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.GoldenSetConfirmationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RubricAuthoringPermissions;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenSetConfirmationService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.BundleViolation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.http.HttpStatus;

/** Casos de prueba nuevos de un pack: solo docentes del curso, con clave. */
class CourseGoldenSetConfirmationControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID PACK = UUID.randomUUID();
  private static final UUID KEY = UUID.randomUUID();
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);
  private static final GoldenSetConfirmationRequest BODY =
      new GoldenSetConfirmationRequest("MANUAL", "Casos", bundle(3).get("golden_cases"), null);

  private final GoldenSetConfirmationService confirmation = mock(GoldenSetConfirmationService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final RubricAuthoringPermissions permissions = mock(RubricAuthoringPermissions.class);
  private final CourseGoldenSetConfirmationController controller =
      new CourseGoldenSetConfirmationController(confirmation, auth, courses, permissions);

  CourseGoldenSetConfirmationControllerTest() {
    when(auth.requirePermittedUser()).thenReturn(ACTOR);
  }

  private static MockHttpServletRequest headers(String key) {
    var headers = new MockHttpServletRequest();
    if (key != null) {
      headers.addHeader("Idempotency-Key", key);
    }
    headers.addHeader("x-request-id", "req-1");
    headers.addHeader("Traceparent", "00-abc-01");
    return headers;
  }

  @Test
  void thePickedModelTravelsToTheConfirmation() {
    UUID model = UUID.randomUUID();
    when(confirmation.confirm(any(), any(), any())).thenReturn(new GoldenSetConfirmationService.Confirmed(
        UUID.randomUUID(), UUID.randomUUID(), "QUEUED"));

    controller.confirm(COURSE, PACK, headers(KEY.toString()),
        new GoldenSetConfirmationRequest("MANUAL", "Casos", bundle(3).get("golden_cases"), model));

    verify(confirmation).confirm(any(GoldenSetConfirmationService.Confirmation.class), eq(model),
        any(CallerIdentity.class));
  }

  @Test
  void confirmsWithTraceAndReturns201() {
    UUID run = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    when(confirmation.confirm(any(), any(), any())).thenReturn(new GoldenSetConfirmationService.Confirmed(golden, run,
        "QUEUED"));

    var response = controller.confirm(COURSE, PACK, headers(KEY.toString()), BODY);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody().goldenSetVersionId()).isEqualTo(golden);
    assertThat(response.getBody().links().get("calibration_run")).endsWith(run.toString());
    var request = ArgumentCaptor.forClass(GoldenSetConfirmationService.Confirmation.class);
    var actor = ArgumentCaptor.forClass(CallerIdentity.class);
    verify(confirmation).confirm(request.capture(), eq((java.util.UUID) null), actor.capture());
    assertThat(request.getValue().rubricVersionId()).isEqualTo(PACK);
    assertThat(request.getValue().idempotencyKey()).isEqualTo(KEY);
    assertThat(request.getValue().goldenCases()).hasSize(3);
    assertThat(actor.getValue().requestId()).isEqualTo("req-1");
    assertThat(actor.getValue().traceparent()).isEqualTo("00-abc-01");
    verify(courses).requireCourseMutation(COURSE, ACTOR);
    verify(permissions).requireRubricAndGoldenSetWrite();
  }

  @Test
  void confirmsWithEmptyJustificationsAndReturns201() {
    UUID run = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    var cases = bundle(3).get("golden_cases");
    for (int i = 0; i < cases.size(); i++) {
      var justifications = (ObjectNode) cases.get(i).get("score_justifications");
      justifications.put("autonomia", "");
      justifications.putNull("claridad");
    }
    var bodyWithEmptyJustifications = new GoldenSetConfirmationRequest("MANUAL", "Casos", cases, null);
    when(confirmation.confirm(any(), any(), any())).thenReturn(new GoldenSetConfirmationService.Confirmed(golden, run,
        "QUEUED"));

    var response = controller.confirm(COURSE, PACK, headers(KEY.toString()), bodyWithEmptyJustifications);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody().goldenSetVersionId()).isEqualTo(golden);
  }

  @Test
  void aMissingOrMalformedKeyIs422() {
    for (String key : new String[] {null, " ", "no-es-uuid"}) {
      assertThatThrownBy(() -> controller.confirm(COURSE, PACK, headers(key), BODY))
          .isInstanceOfSatisfying(CodedException.class,
              e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
    }
    verifyNoInteractions(confirmation);
  }

  @Test
  void anotherCourseOrMissingWriteCodesStopBeforeAnyWork() {
    doThrow(new PermissionDeniedException()).when(permissions).requireRubricAndGoldenSetWrite();
    assertThatThrownBy(() -> controller.confirm(COURSE, PACK, headers(KEY.toString()), BODY))
        .isInstanceOf(PermissionDeniedException.class);
    doThrow(new CodedException("FORBIDDEN", "no")).when(courses).requireCourseMutation(COURSE, ACTOR);
    assertThatThrownBy(() -> controller.confirm(COURSE, PACK, headers(KEY.toString()), BODY))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code()).isEqualTo("FORBIDDEN"));
    verifyNoInteractions(confirmation);
  }

  @Test
  void invalidCasesBecome422WithAnErrorPerPath() {
    when(confirmation.confirm(any(), any(), any())).thenThrow(new InvalidRubricBundleException(
        InvalidRubricBundleException.INVALID, List.of(new BundleViolation("golden_cases[0].transcript", "X", "m"))));

    assertThatThrownBy(() -> controller.confirm(COURSE, PACK, headers(KEY.toString()), BODY))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("RUBRIC_BUNDLE_INVALID");
          assertThat(e.errors()).singleElement()
              .satisfies(err -> assertThat(err).containsEntry("field", "golden_cases[0].transcript"));
          assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        });
  }

  @Test
  void theNewConflictCodesAnswer409() {
    for (String code : List.of("LLM_RUBRIC_NAME_TAKEN", "LLM_RUBRIC_DUPLICATE_CONTENT", "LLM_GOLDEN_SET_NAME_TAKEN")) {
      assertThat(LlmErrorCode.statusOf(new CodedException(code, "x"))).isEqualTo(HttpStatus.CONFLICT);
    }
  }
}
