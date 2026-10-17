package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

/** Causas tipadas de diferimiento de D-162. Fija el cuarteto aprobado.
 * Sólo dos causas tienen productor en Fase 4; las otras dos existen para
 * persistir el estado cuando su disparador llegue desde calibración o
 * seguridad, sin inventar aquí un productor que no existe. */
public enum DeferralCause {
  /** La calibración o rúbrica configurada no está disponible. */
  CALIBRATION_UNAVAILABLE,
  /** El evaluador no pudo producir una evaluación. */
  EVALUATOR_UNAVAILABLE,
  /** La calibración histórica exige recalibrar antes de evaluar. */
  CALIBRATION_RECALIBRATION_REQUIRED,
  /** El perfil histórico quedó suspendido por seguridad. */
  PROFILE_SECURITY_SUSPENDED;

  /** Motivo de diferimiento: falta la rúbrica instanciada configurada. */
  public static final String REASON_RUBRIC_UNAVAILABLE = "RUBRIC_UNAVAILABLE";
  /** Motivo de diferimiento: el evaluador no estuvo disponible. */
  public static final String REASON_MODEL_UNAVAILABLE = "MODEL_UNAVAILABLE";
  /** Motivo de diferimiento: la respuesta del evaluador no fue válida. */
  public static final String REASON_INVALID_MODEL_RESPONSE = "INVALID_MODEL_RESPONSE";
  /** Motivo de diferimiento por un error inesperado durante la evaluación. */
  public static final String REASON_UNEXPECTED_ERROR = "UNEXPECTED_ERROR";

  /** Traduce el motivo de diferimiento de la aplicación a su causa tipada.
   * El mapeo es explícito y total para los motivos conocidos; un motivo sin
   * causa declarada falla de forma ruidosa, nunca cae en una causa por defecto.
   * @param reason motivo de diferimiento emitido por el servicio
   * @return la causa tipada D-162 correspondiente
   * @throws IllegalArgumentException si el motivo es nulo o no está mapeado */
  public static DeferralCause fromReason(String reason) {
    if (reason == null) {
      throw new IllegalArgumentException("El motivo de diferimiento es obligatorio");
    }
    return switch (reason) {
      case REASON_RUBRIC_UNAVAILABLE -> CALIBRATION_UNAVAILABLE;
      case REASON_MODEL_UNAVAILABLE, REASON_INVALID_MODEL_RESPONSE, REASON_UNEXPECTED_ERROR ->
          EVALUATOR_UNAVAILABLE;
      default -> throw new IllegalArgumentException(
          "Motivo de diferimiento sin causa tipada D-162: " + reason);
    };
  }

  /** Indica si esta fase produce la causa en algún punto del flujo.
   * @return true sólo para las causas con productor demostrable en Fase 4 */
  public boolean hasProducerInPhase4() {
    return this == CALIBRATION_UNAVAILABLE || this == EVALUATOR_UNAVAILABLE;
  }
}
