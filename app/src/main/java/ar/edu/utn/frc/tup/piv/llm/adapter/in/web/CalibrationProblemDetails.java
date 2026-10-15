package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

/**
 * Maps calibration failures to safe public details (Fase 7 RFC 7807 codes).
 */
public final class CalibrationProblemDetails {

  /** Código RFC 7807: disable sin motivo. */
  public static final String CODE_VERIFICATION_DISABLE_REASON_REQUIRED =
      "VERIFICATION_DISABLE_REASON_REQUIRED";
  /** Código RFC 7807: verificación manual sin motivo. */
  public static final String CODE_MANUAL_VERIFICATION_REASON_REQUIRED =
      "MANUAL_VERIFICATION_REASON_REQUIRED";
  /** Código RFC 7807: verificación no encontrada. */
  public static final String CODE_VERIFICATION_NOT_FOUND =
      "VERIFICATION_NOT_FOUND";
  /** Código RFC 7807: ventana ya abierta. */
  public static final String CODE_VERIFICATION_ALREADY_OPEN =
      "VERIFICATION_ALREADY_OPEN";
  /** Código RFC 7807: corrida histórica no reactivable. */
  public static final String CODE_HISTORICAL_CALIBRATION_NOT_REACTIVATABLE =
      "HISTORICAL_CALIBRATION_NOT_REACTIVATABLE";
  /** Código RFC 7807: sin deployment elegible calibrado. */
  public static final String CODE_CALIBRATED_PROVIDER_UNAVAILABLE =
      "CALIBRATED_PROVIDER_UNAVAILABLE";
  /** Código RFC 7807: verificación pendiente. */
  public static final String CODE_CALIBRATION_VERIFICATION_PENDING =
      "CALIBRATION_VERIFICATION_PENDING";
  /** Código RFC 7807: precondición de reactivación fallida. */
  public static final String CODE_REACTIVATION_PRECONDITION_FAILED =
      "REACTIVATION_PRECONDITION_FAILED";
  /** Código RFC 7807: deployment evaluador indisponible. */
  public static final String CODE_EVALUATOR_UNAVAILABLE =
      "EVALUATOR_UNAVAILABLE";
  /** Código RFC 7807: fallo operativo de verificación. */
  public static final String CODE_VERIFICATION_OPERATIONAL_FAILURE =
      "VERIFICATION_OPERATIONAL_FAILURE";
  /** Código RFC 7807: fallback prohibido para evaluador. */
  public static final String CODE_EVALUATOR_FALLBACK_FORBIDDEN =
      "EVALUATOR_FALLBACK_FORBIDDEN";

  /** Prefijo URN estándar para problemas RFC 7807 / RFC 9457 de Tema 07. */
  public static final String TYPE_URN_PREFIX = "urn:tpi:llm:problem:";

  private CalibrationProblemDetails() { }

  /**
   * Resuelve el código seguro a partir de la excepción.
   *
   * @param exception excepción ocurrida
   * @return código de error seguro
   */
  public static String code(RuntimeException exception) {
    String message = exception.getMessage();
    if (message != null && (message.matches("(CALIBRATION|SUBCALIBRATION|VERIFICATION)_[A-Z0-9_]+")
        || CODE_HISTORICAL_CALIBRATION_NOT_REACTIVATABLE.equals(message)
        || CODE_MANUAL_VERIFICATION_REASON_REQUIRED.equals(message)
        || CODE_REACTIVATION_PRECONDITION_FAILED.equals(message)
        || CODE_EVALUATOR_UNAVAILABLE.equals(message)
        || CODE_EVALUATOR_FALLBACK_FORBIDDEN.equals(message)
        || CODE_CALIBRATED_PROVIDER_UNAVAILABLE.equals(message)
        || CODE_CALIBRATION_VERIFICATION_PENDING.equals(message)
        || CODE_VERIFICATION_ALREADY_OPEN.equals(message)
        || CODE_VERIFICATION_OPERATIONAL_FAILURE.equals(message))) {
      return message;
    }
    return "GENERIC_ERROR";
  }

  /**
   * Genera el detalle seguro no sensible para el cliente HTTP.
   *
   * @param exception excepción ocurrida
   * @param code código resuelto
   * @return mensaje de detalle no sensible
   */
  public static String detail(RuntimeException exception, String code) {
    return code.startsWith("CALIBRATION_")
        || code.startsWith("SUBCALIBRATION_")
        || code.startsWith("VERIFICATION_")
        || CODE_HISTORICAL_CALIBRATION_NOT_REACTIVATABLE.equals(code)
        || CODE_MANUAL_VERIFICATION_REASON_REQUIRED.equals(code)
        || CODE_REACTIVATION_PRECONDITION_FAILED.equals(code)
        || CODE_EVALUATOR_UNAVAILABLE.equals(code)
        || CODE_EVALUATOR_FALLBACK_FORBIDDEN.equals(code)
        || CODE_CALIBRATED_PROVIDER_UNAVAILABLE.equals(code)
        || CODE_CALIBRATION_VERIFICATION_PENDING.equals(code)
        || CODE_VERIFICATION_ALREADY_OPEN.equals(code)
        ? "La operación de calibración no pudo completarse." : exception.getMessage();
  }

  /** Resolves HTTP status for a stable calibration code.
   * @param code stable public error code
   * @param fallback status for codes outside this package
   * @return mapped status */
  public static org.springframework.http.HttpStatus status(String code,
      org.springframework.http.HttpStatus fallback) {
    return switch (code) {
      case CODE_VERIFICATION_DISABLE_REASON_REQUIRED, CODE_MANUAL_VERIFICATION_REASON_REQUIRED ->
          org.springframework.http.HttpStatus.BAD_REQUEST;
      case CODE_VERIFICATION_NOT_FOUND -> org.springframework.http.HttpStatus.NOT_FOUND;
      case CODE_REACTIVATION_PRECONDITION_FAILED ->
          org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;
      case CODE_EVALUATOR_UNAVAILABLE, CODE_VERIFICATION_OPERATIONAL_FAILURE ->
          org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
      case CODE_VERIFICATION_ALREADY_OPEN, CODE_HISTORICAL_CALIBRATION_NOT_REACTIVATABLE,
              CODE_CALIBRATED_PROVIDER_UNAVAILABLE, CODE_CALIBRATION_VERIFICATION_PENDING,
              CODE_EVALUATOR_FALLBACK_FORBIDDEN -> org.springframework.http.HttpStatus.CONFLICT;
      default -> fallback;
    };
  }

  /** Safe public detail for stable Phase 7 calibration failures.
   * @param code stable public error code
   * @return generic detail that cannot expose provider output */
  public static String problemDetail(String code) {
    return "La operación de verificación de calibración no pudo completarse.";
  }

  /** Stable type URN for a Phase 7 calibration error.
   * @param code stable public error code
   * @return type URN */
  public static java.net.URI type(String code) {
    String suffix = code.toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    return java.net.URI.create(TYPE_URN_PREFIX + suffix);
  }
}
