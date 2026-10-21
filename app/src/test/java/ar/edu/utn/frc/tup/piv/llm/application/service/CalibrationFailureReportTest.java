package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationFailureReportTest {
  @Test
  void diagnosesProviderFailuresFromStructuredMetadata() {
    assertThat(CalibrationFailureReport.diagnose(
        new ProviderException("PROVIDER_HTTP_429", "mensaje redactado", null,
            ProviderFailure.http(429)), "m"))
        .extracting(CalibrationFailureReport.Diagnostic::code)
        .isEqualTo("PROVIDER_RATE_LIMIT");
    assertThat(CalibrationFailureReport.diagnose(
        new ProviderException("PROVIDER_HTTP_503", "mensaje redactado", null,
            ProviderFailure.http(503)), "m"))
        .extracting(CalibrationFailureReport.Diagnostic::code)
        .isEqualTo("PROVIDER_UNAVAILABLE");
    assertThat(CalibrationFailureReport.diagnose(
        new ProviderException("PROVIDER_CONNECTION_FAILED", "mensaje redactado", null,
            ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE)), "m"))
        .extracting(CalibrationFailureReport.Diagnostic::code)
        .isEqualTo("PROVIDER_CONNECTION_FAILED");
  }

  @Test
  void diagnosesTheCalibrationPermissionFailures() {
    UUID cohort = UUID.randomUUID();
    assertThat(CalibrationFailureReport.diagnose(
        new CourseAiDisabledException(cohort, null), "m"))
        .extracting(CalibrationFailureReport.Diagnostic::code)
        .isEqualTo("AI_DISABLED");
    assertThat(CalibrationFailureReport.diagnose(
        new CourseCohortNotFoundException(cohort), "m"))
        .extracting(CalibrationFailureReport.Diagnostic::code)
        .isEqualTo("COURSE_COHORT_NOT_FOUND");
    assertThat(CalibrationFailureReport.diagnose(
        new CalibrationDependencyUnavailableException(cohort), "m"))
        .extracting(CalibrationFailureReport.Diagnostic::code)
        .isEqualTo("CALIBRATION_DEPENDENCY_UNAVAILABLE");
  }
}
