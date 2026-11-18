package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registra y diagnostica la falla de una corrida de calibración, sin secretos. */
final class CalibrationFailureReport {
  /** HTTP response code for provider rate limiting. */
  private static final int RATE_LIMIT_STATUS = 429;
  /** Inclusive lower bound for HTTP server errors. */
  private static final int SERVER_ERROR_MIN_STATUS = 500;
  /** Exclusive upper bound for HTTP server errors. */
  private static final int SERVER_ERROR_MAX_STATUS = 600;
  /** Código de una respuesta del modelo que no tiene el formato pedido. */
  private static final String MALFORMED_MODEL_RESPONSE = "MALFORMED_MODEL_RESPONSE";
  /** Código del tope de tiempo de la corrida (no es una falla del proveedor). */
  private static final String TIME_BUDGET_EXCEEDED = CalibrationCaseEvaluator.FAILURE_TIME_BUDGET_EXCEEDED;
  /** Profundidad máxima de causas que se recorren. */
  private static final int MAX_CAUSE_DEPTH = 8;
  /** Logger para fallas de ejecución de una corrida. */
  private static final Logger LOG = LoggerFactory.getLogger(CalibrationFailureReport.class);

  private CalibrationFailureReport() { }

  /** Registra el fallo con su categoría y status HTTP seguros.
   * @param runId corrida que falló
   * @param failure causa de la falla */
  static void record(UUID runId, Exception failure) {
    String cause = failure.getClass().getSimpleName();
    Object category = null;
    Object httpStatus = null;
    if (failure instanceof ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException provider) {
      cause = provider.code();
      category = provider.metadata().category();
      httpStatus = provider.metadata().httpStatus();
    } else if (failure instanceof CodedException coded) {
      cause = coded.code();
    }
    LOG.error(
        "Calibration failed for run {} (cause={}, category={}, httpStatus={})",
        runId,
        cause,
        category,
        httpStatus);
  }

  /** @param failure causa de la falla
   * @param modelId modelo evaluado, si se conoce
   * @return código estable y detalle seguro para mostrar */
  static Diagnostic diagnose(Exception failure, String modelId) {
    if (failure instanceof CalibrationDependencyUnavailableException) {
      return new Diagnostic("CALIBRATION_DEPENDENCY_UNAVAILABLE",
          "No se pudo confirmar el permiso de calibración con Cursos. Reintentá más tarde.");
    }
    if (backofficeUnavailable(failure)) {
      return new Diagnostic("CALIBRATION_DEPENDENCY_UNAVAILABLE",
          "No se pudo leer la configuración de calibración (PAR-14) de Backoffice. Reintentá más tarde.");
    }
    if (failure instanceof CourseCohortNotFoundException) {
      return new Diagnostic("COURSE_COHORT_NOT_FOUND",
          "La cohorte no existe o está dada de baja.");
    }
    if (failure instanceof CourseAiDisabledException) {
      return new Diagnostic("AI_DISABLED", "Este curso no usa IA.");
    }
    String message = failure.getMessage() == null ? "" : failure.getMessage();
    if (failure instanceof MalformedCaseResponseException malformed) {
      return new Diagnostic(MALFORMED_MODEL_RESPONSE, malformed.userDetail(modelId));
    }
    if (message.contains("formato de evaluación")) {
      return new Diagnostic(
          MALFORMED_MODEL_RESPONSE,
          "El modelo respondió, pero no en el formato de evaluación requerido.");
    }
    if (isTimeBudgetExceeded(failure)) {
      return new Diagnostic(
          TIME_BUDGET_EXCEEDED,
          "La calibración superó el tiempo máximo porque el proveedor respondió lento."
              + " Reintentá en unos minutos.");
    }
    if (isProviderTimeout(failure)) {
      return new Diagnostic(
          "PROVIDER_TIMEOUT",
          "El proveedor tardó demasiado en responder. Reintentá en unos minutos.");
    }
    Diagnostic provider = providerDiagnosis(failure);
    return provider != null ? provider : new Diagnostic(
        "CALIBRATION_EXECUTION_FAILED",
        "La calibración no pudo completarse. Revisá la configuración del modelo e intentá"
            + " nuevamente.");
  }

  private static Diagnostic providerDiagnosis(Exception failure) {
    if (failure instanceof ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException provider
        && provider.metadata().httpStatus() != null
        && provider.metadata().httpStatus() == RATE_LIMIT_STATUS) {
      return new Diagnostic(
          "PROVIDER_RATE_LIMIT",
          "El proveedor limitó las solicitudes. Esperá un momento y reintentá.");
    }
    if (failure instanceof ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException provider
        && provider.metadata().httpStatus() != null
        && provider.metadata().httpStatus() >= SERVER_ERROR_MIN_STATUS
        && provider.metadata().httpStatus() < SERVER_ERROR_MAX_STATUS) {
      return new Diagnostic(
          "PROVIDER_UNAVAILABLE", "El proveedor tuvo un error temporal. Reintentá más tarde.");
    }
    if (failure instanceof ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException provider
        && (provider.metadata().category()
            == ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.TRANSPORT_FAILURE
            || "PROVIDER_CONNECTION_FAILED".equals(provider.code()))) {
      return new Diagnostic(
          "PROVIDER_CONNECTION_FAILED",
          "No se pudo conectar con el proveedor. Verificá la credencial, el modelo y la"
              + " conectividad.");
    }
    return null;
  }

  // El proveedor no respondió a tiempo, también si la falla llega envuelta. El
  // tope de tiempo de la corrida conserva su diagnóstico de siempre.
  private static boolean isProviderTimeout(Throwable failure) {
    Throwable current = failure;
    for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
      if (current instanceof ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException provider
          && provider.metadata().category()
              == ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.TIMEOUT
          && !TIME_BUDGET_EXCEEDED.equals(provider.code())) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  // El tope de tiempo de la corrida tiene su diagnóstico, aunque llegue envuelto.
  private static boolean isTimeBudgetExceeded(Throwable failure) {
    Throwable current = failure;
    for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
      if (current instanceof ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException provider
          && TIME_BUDGET_EXCEEDED.equals(provider.code())) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  private static boolean backofficeUnavailable(Exception failure) {
    return failure instanceof CodedException coded && "SERVICE_UNAVAILABLE".equals(coded.code())
        && "backoffice".equals(coded.params().get("dependency"));
  }

  /** Diagnóstico de una falla.
   * @param code código estable
   * @param detail detalle seguro para mostrar */
  record Diagnostic(String code, String detail) {
    /** @return true si la falla es del modelo y no del entorno */
    boolean blamesModel() {
      return MALFORMED_MODEL_RESPONSE.equals(code);
    }
  }
}
