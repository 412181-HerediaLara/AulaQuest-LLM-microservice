package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;

/** Los cinco tokens de calibración conservan el type URN que emitía el handler de ISE. */
class ApiExceptionHandlerCalibrationTokenTypeTest {
  private static final String DETAIL = "La operación de verificación de calibración no pudo completarse.";
  private final ApiExceptionHandler handler = new ApiExceptionHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest();

  @Test
  void tokenCodesKeepTypeTitleStatusDetailAndCode() {
    Map<String, String> expectedTypes = Map.of(
        "CALIBRATION_OVERLAY_REVISION_CONFLICT", "calibration-overlay-revision-conflict",
        "CALIBRATION_BASELINE_NOT_FOUND", "calibration-baseline-not-found",
        "CALIBRATION_CALLER_NOT_FOUND", "calibration-caller-not-found",
        "CALIBRATION_POLICY_VERSION_CONFLICT", "calibration-policy-version-conflict",
        "CALIBRATION_RESOURCE_NOT_ELIGIBLE", "calibration-resource-not-eligible");

    expectedTypes.forEach((code, suffix) -> {
      ProblemDetail problem =
          handler.codedException(CatalogCodes.calibrationConflict(code, Map.of()), request);

      assertThat(problem.getType().toString()).isEqualTo("urn:tpi:llm:problem:" + suffix);
      assertThat(problem.getTitle()).isEqualTo("Conflict");
      assertThat(problem.getStatus()).isEqualTo(409);
      assertThat(problem.getDetail()).isEqualTo(DETAIL);
      assertThat(problem.getProperties()).containsEntry("code", code).doesNotContainKey("error");
    });
  }

  @Test
  void otherCalibrationCodesKeepTheDefaultType() {
    ProblemDetail problem = handler.codedException(
        new CodedException(
            "CALIBRATION_DRAFT_REVISION_CONFLICT", "x"), request);

    assertThat(problem.getType().toString()).isEqualTo("about:blank");
  }

  @Test
  void verificationTokensKeepTypeStatusAndDetailWithoutErrorExtension() {
    Map<String, Integer> statuses = Map.of(
        "MANUAL_VERIFICATION_REASON_REQUIRED", 400,
        "VERIFICATION_DISABLE_REASON_REQUIRED", 400,
        "VERIFICATION_NOT_FOUND", 404,
        "VERIFICATION_ALREADY_OPEN", 409,
        "HISTORICAL_CALIBRATION_NOT_REACTIVATABLE", 409,
        "CALIBRATED_PROVIDER_UNAVAILABLE", 409,
        "CALIBRATION_ACTIVATION_CONFLICT", 409,
        "CALIBRATION_ACTIVATION_NOT_ACTIVE", 409,
        "REACTIVATION_PRECONDITION_FAILED", 422);

    statuses.forEach((code, status) -> {
      ProblemDetail problem = handler.codedException(
          CatalogCodes.calibrationConflict(code, Map.of("courseId", "c-1")), request);

      assertThat(problem.getType().toString())
          .isEqualTo("urn:tpi:llm:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-'));
      assertThat(problem.getStatus()).isEqualTo(status);
      assertThat(problem.getDetail()).isEqualTo(DETAIL);
      assertThat(problem.getProperties())
          .containsEntry("code", code)
          .containsEntry("params", Map.of("courseId", "c-1"))
          .doesNotContainKey("error");
    });
  }

  @Test
  void aVerificationCodeWithItsOwnDetailKeepsTheDefaultTypeAndLegacyStatus() {
    ProblemDetail problem = handler.codedException(
        new CodedException(
            "VERIFICATION_NOT_FOUND", "verification policy does not exist").withHttpStatus(409),
        request);

    assertThat(problem.getType().toString()).isEqualTo("about:blank");
    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getDetail()).isEqualTo("verification policy does not exist");
    assertThat(problem.getProperties()).containsEntry("code", "VERIFICATION_NOT_FOUND");
  }

  @Test
  void hierarchyAndOverlayTokensKeepTypeStatusAndDetailWithoutErrorExtension() {
    Map<String, Integer> statuses = Map.of(
        "CALIBRATION_RUN_NOT_FOUND", 409,
        "CALIBRATION_RUN_TARGETS_MISSING", 409,
        "CALIBRATION_CHALLENGE_NOT_ELIGIBLE", 409,
        "CALIBRATION_REBASE_CONFLICT", 409,
        "CALIBRATION_PRECONDITION_REQUIRED", 409,
        "CALIBRATION_DRAFT_EXPIRED", 409,
        "CALIBRATION_OVERLAY_INVALID", 422,
        "CALIBRATION_OVERLAY_WEIGHT_INVALID", 422,
        "CALIBRATION_OVERLAY_SKILL_INVALID", 422,
        "CALIBRATION_GOLDEN_SET_NOT_AVAILABLE", 422);

    statuses.forEach((code, status) -> {
      ProblemDetail problem =
          handler.codedException(CatalogCodes.calibrationConflict(code, Map.of()), request);

      assertThat(problem.getType().toString())
          .isEqualTo("urn:tpi:llm:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-'));
      assertThat(problem.getStatus()).isEqualTo(status);
      assertThat(problem.getDetail()).isEqualTo(DETAIL);
      assertThat(problem.getProperties()).containsEntry("code", code).doesNotContainKey("error");
    });
  }
}
