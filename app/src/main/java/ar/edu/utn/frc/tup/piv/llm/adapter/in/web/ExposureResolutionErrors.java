package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.util.Map;

/** Traduce los rechazos de la resolución administrativa a un ProblemDetail que el administrador
 * puede accionar: cada caso lleva su detalle y {@code params.reason} estable (documentados en el
 * OpenAPI), en lugar del {@code operation_unavailable} genérico del ledger. */
final class ExposureResolutionErrors {
  /** Clave del motivo en {@code params}. */
  private static final String REASON = "reason";

  private ExposureResolutionErrors() { }

  /** @return 404 para una operación inexistente en la cohorte u organización del administrador */
  static CodedException notFound() {
    return LlmErrorCode.NOT_FOUND.exception("La operación económica no existe en esta cohorte");
  }

  /** @param failure rechazo del ledger
   * @return excepción con estado, detalle y motivo específicos; otros motivos siguen el manejo económico común */
  static RuntimeException of(EconomicFailure failure) {
    return switch (failure.reason()) {
      case MISSING_CONFIGURATION -> notFound();
      case OPERATION_CLOSED -> conflict("NOT_EXPOSED",
          "La operación no está EXPOSED, ya fue resuelta o no retiene saldo");
      case STALE_CLAIM -> conflict("STALE_GENERATION",
          "expected_generation no coincide con la generación actual de la operación");
      case ATTEMPT_IN_FLIGHT -> conflict("IN_FLIGHT",
          "La solicitud sigue abierta, el lease está vigente o hay un intento sin evidencia");
      case INVALID_EVIDENCE -> conflict("USAGE_KNOWN",
          "La operación tiene usage reportado: corresponde liquidar la evidencia, no asumirla como pérdida");
      case IDEMPOTENCY_CONFLICT -> LlmErrorCode.LLM_IDEMPOTENCY_KEY_REUSED.exception(
          "La Idempotency-Key ya identifica otra resolución", Map.<String, Object>of(REASON, "IDEMPOTENCY_CONFLICT"));
      default -> failure;
    };
  }

  private static CodedException conflict(String reason, String detail) {
    return LlmErrorCode.LLM_OPERATION_UNAVAILABLE.exception(detail, Map.<String, Object>of(REASON, reason));
  }
}
