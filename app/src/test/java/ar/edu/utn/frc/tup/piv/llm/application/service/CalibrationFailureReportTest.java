package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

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
  void aProviderTimeoutIsDiagnosedAsSuchAlsoWhenWrapped() {
    var timeout = new ProviderException("PROVIDER_INVOCATION_FAILED", "redactado", null,
        ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    var diagnostic = CalibrationFailureReport.diagnose(timeout, "m");
    assertThat(diagnostic.code()).isEqualTo("PROVIDER_TIMEOUT");
    assertThat(diagnostic.detail()).isEqualTo(
        "El proveedor tardó demasiado en responder. Reintentá en unos minutos.");
    assertThat(diagnostic.blamesModel()).isFalse();
    assertThat(CalibrationFailureReport.diagnose(
        new IllegalStateException("Falló una repetición de calibración", timeout), "m").code())
        .isEqualTo("PROVIDER_TIMEOUT");
  }

  @Test
  void theRunTimeBudgetHasItsOwnDiagnosisAlsoWhenWrapped() {
    var budget = new ProviderException("CALIBRATION_TIME_BUDGET_EXCEEDED", "tope", null,
        ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
    var diagnostic = CalibrationFailureReport.diagnose(budget, "m");
    assertThat(diagnostic.code()).isEqualTo("CALIBRATION_TIME_BUDGET_EXCEEDED");
    assertThat(diagnostic.detail()).isEqualTo("La calibración superó el tiempo máximo porque el"
        + " proveedor respondió lento. Reintentá en unos minutos.");
    assertThat(diagnostic.blamesModel()).isFalse();
    assertThat(CalibrationFailureReport.diagnose(
        new IllegalStateException("envuelto", budget), "m").code())
        .isEqualTo("CALIBRATION_TIME_BUDGET_EXCEEDED");
  }

  @Test
  void otherFailuresKeepTheirDiagnosis() {
    assertThat(CalibrationFailureReport.diagnose(
        new ProviderException("X", "x", null, ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST)), "m")
        .code()).isEqualTo("CALIBRATION_EXECUTION_FAILED");
    assertThat(CalibrationFailureReport.diagnose(new IllegalStateException("boom"), "m").code())
        .isEqualTo("CALIBRATION_EXECUTION_FAILED");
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

  @Test
  void onlyAMalformedModelResponseBlamesTheModel() {
    assertThat(CalibrationFailureReport.diagnose(
        new IllegalStateException("sin formato de evaluación"), "m").blamesModel()).isTrue();
    assertThat(CalibrationFailureReport.diagnose(
        new ProviderException("PROVIDER_HTTP_429", "redactado", null, ProviderFailure.http(429)), "m")
        .blamesModel()).isFalse();
    assertThat(CalibrationFailureReport.diagnose(
        new CodedException("ALGUN_CODIGO", "detalle"), "m").blamesModel()).isFalse();
    assertThat(CalibrationFailureReport.diagnose(
        new CourseAiDisabledException(UUID.randomUUID(), null), "m").blamesModel()).isFalse();
  }

  @Test
  void logsTheCodeOfACodedExceptionInsteadOfItsClassName() {
    var logger = (Logger) LoggerFactory.getLogger(CalibrationFailureReport.class);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      CalibrationFailureReport.record(UUID.randomUUID(), new CodedException("ALGUN_CODIGO", "detalle"));
      CalibrationFailureReport.record(UUID.randomUUID(), new IllegalStateException("boom"));
    } finally {
      logger.detachAppender(appender);
    }

    assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage)
        .anyMatch(line -> line.contains("cause=ALGUN_CODIGO,"))
        .anyMatch(line -> line.contains("cause=IllegalStateException,"))
        .noneMatch(line -> line.contains("detalle") || line.contains("boom"));
  }
}
