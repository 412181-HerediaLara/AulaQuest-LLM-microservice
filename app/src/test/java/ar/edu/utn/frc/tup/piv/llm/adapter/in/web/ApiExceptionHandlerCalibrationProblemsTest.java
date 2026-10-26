package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationBudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationCancellationUnsupportedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationLifecycleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetIncompleteException;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.exception.AppealAlreadyExistsException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

/**
 * Problemas RFC 7807 de calibración, presets y apelaciones de {@link ApiExceptionHandler}: estado,
 * código estable y correlación, sin exponer el detalle interno del recurso.
 */
class ApiExceptionHandlerCalibrationProblemsTest {
  private final ApiExceptionHandler handler = new ApiExceptionHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest();

  ApiExceptionHandlerCalibrationProblemsTest() {
    request.addHeader("X-Request-Id", "req-problems");
    request.addHeader("traceparent", "00-trace-problems-01");
  }

  @Test
  void calibrationResourcesHideWhetherTheyExist() {
    var verification = handler.calibrationVerificationNotFound(
        new CalibrationManualVerificationController.CalibrationVerificationNotFoundException(),
        request);
    var resource = handler.notFound(
        new ResourceNotFoundException("CALIBRATION_RESOURCE_NOT_FOUND"), request);
    var status = handler.statusException(
        new ResponseStatusException(HttpStatus.FORBIDDEN, "CALIBRATION_RESOURCE_NOT_FOUND"),
        request);

    assertThat(verification.getStatus()).isEqualTo(404);
    assertThat(verification.getProperties())
        .containsEntry("code", "CALIBRATION_RESOURCE_NOT_FOUND")
        .containsEntry("error", "not_found")
        .containsEntry("request_id", "req-problems")
        .containsEntry("traceparent", "00-trace-problems-01");
    assertThat(resource.getProperties()).containsEntry("code", "CALIBRATION_RESOURCE_NOT_FOUND");
    assertThat(status.getStatus()).isEqualTo(403);
    assertThat(status.getProperties()).containsEntry("code", "CALIBRATION_RESOURCE_NOT_FOUND");
  }

  @Test
  void calibrationConflictsUseStableCodes() {
    assertThat(handler.calibrationActivationConflict(request).getProperties())
        .containsEntry("code", "CALIBRATION_ACTIVATION_CONFLICT");
    assertThat(handler.calibrationDraftRevisionConflict(request).getStatus()).isEqualTo(409);
    assertThat(handler.calibrationDraftRevisionConflict(request).getProperties())
        .containsEntry("code", "CALIBRATION_DRAFT_REVISION_CONFLICT");

    var cancellation = handler.calibrationOperationFailure(
        new CalibrationCancellationUnsupportedException(), request);
    var budget = handler.calibrationOperationFailure(
        new CalibrationBudgetExceededException(), request);
    assertThat(cancellation.getStatus()).isEqualTo(409);
    assertThat(cancellation.getProperties())
        .containsEntry("code", "CALIBRATION_CANCELLATION_UNSUPPORTED");
    assertThat(budget.getStatus()).isEqualTo(413);
    assertThat(budget.getProperties()).containsEntry("code", "CALIBRATION_BUDGET_EXCEEDED");
  }

  @Test
  void forbiddenCalibrationOperationsAndIncompleteGoldenSets() {
    var notAllowed = handler.calibrationOperationNotAllowed(
        new CalibrationLifecycleService.CalibrationOperationNotAllowedException(), request);
    var incomplete = handler.incompleteDerivedGoldenSet(new GoldenSetIncompleteException(3), request);

    assertThat(notAllowed.getStatus()).isEqualTo(403);
    assertThat(notAllowed.getProperties())
        .containsEntry("error", "CALIBRATION_OPERATION_NOT_ALLOWED");
    assertThat(incomplete.getStatus()).isEqualTo(400);
    assertThat(incomplete.getProperties())
        .containsEntry("code", "CALIBRATION_GOLDEN_SET_INCOMPLETE")
        .containsEntry("error", "validation_error")
        .containsKey("missing_references");
  }

  @Test
  void presetProblemsMapToPayloadValidationAndForbidden() {
    var tooLarge = handler.presetSnapshotTooLarge(
        new EvaluationPresetService.SnapshotSizeException("snapshot demasiado grande"), request);
    var visibility = handler.invalidPresetVisibility(
        new EvaluationPresetService.InvalidPresetVisibilityException("visibilidad inválida"),
        request);
    var course = handler.presetCourseForbidden(
        new EvaluationPresetService.CourseVisibilityException("curso ajeno"), request);

    assertThat(tooLarge.getStatusCode().value()).isEqualTo(413);
    assertThat(tooLarge.getBody()).isNotNull();
    assertThat(tooLarge.getBody().getDetail()).contains("snapshot demasiado grande");
    assertThat(tooLarge.getBody().getProperties())
        .containsEntry("request_id", "req-problems")
        .containsEntry("traceparent", "00-trace-problems-01");
    assertThat(visibility.getStatus()).isEqualTo(400);
    assertThat(visibility.getProperties()).containsEntry("error", "validation_error");
    assertThat(course.getStatus()).isEqualTo(403);
    assertThat(course.getDetail()).contains("curso ajeno");
  }

  @Test
  void duplicatedAppealsPointToTheExistingOneWhenKnown() {
    UUID existing = UUID.randomUUID();

    var known = handler.appealAlreadyExists(new AppealAlreadyExistsException(existing), request);
    var unknown = handler.appealAlreadyExists(new AppealAlreadyExistsException(null), request);

    assertThat(known.getStatus()).isEqualTo(409);
    assertThat(known.getProperties())
        .containsEntry("error", "appeal_already_exists")
        .containsEntry("appeal_id", existing.toString())
        .containsEntry("code", "LLM_APPEAL_ALREADY_EXISTS")
        .containsEntry("params", java.util.Map.of("appealId", existing.toString()));
    assertThat(unknown.getProperties())
        .doesNotContainKey("appeal_id")
        .containsEntry("code", "LLM_APPEAL_ALREADY_EXISTS")
        .containsEntry("params", java.util.Map.of());
  }
}
