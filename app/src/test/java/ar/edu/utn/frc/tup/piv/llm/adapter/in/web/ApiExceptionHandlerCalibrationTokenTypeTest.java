package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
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
}
