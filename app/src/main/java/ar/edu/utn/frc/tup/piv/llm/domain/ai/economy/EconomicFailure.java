package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

/** Rechazo interno; no establece contratos HTTP ni revela datos de la operación. */
public final class EconomicFailure extends RuntimeException {
  /** Serialización de excepciones. */
  private static final long serialVersionUID = 1L;

  /** Motivo tipado para coordinación y métricas de cardinalidad acotada. */
  public enum Reason {
    /** Falta cuenta, corte, tarifa o configuración requerida. */
    MISSING_CONFIGURATION,
    /** La base no permite completar o conocer el resultado del comando. */
    PERSISTENCE_UNAVAILABLE,
    /** El importe no cabe en el disponible. */
    INSUFFICIENT_BALANCE,
    /** La clave ya identifica otro comando. */
    IDEMPOTENCY_CONFLICT,
    /** Capacidad vencida o reemplazada. */
    STALE_CLAIM,
    /** El estado final impide otra transición. */
    OPERATION_CLOSED,
    /** Hay un intento autorizado sin evidencia. */
    ATTEMPT_IN_FLIGHT,
    /** Exposición retenida pendiente de resolución. */
    UNCERTAIN_RESULT,
    /** Evidencia incompatible con el estado persistido. */
    INVALID_EVIDENCE
  }

  /** Motivo seguro, sin prompts, credenciales ni identidades personales. */
  private final Reason failureReason;

  /** @param reasonParam clasificación del rechazo */
  public EconomicFailure(Reason reasonParam) {
    super(reasonParam.name());
    this.failureReason = reasonParam;
  }

  /** @param reasonParam clasificación segura
   * @param cause causa interna conservada para diagnóstico */
  public EconomicFailure(Reason reasonParam, Throwable cause) {
    super(reasonParam.name(), cause);
    this.failureReason = reasonParam;
  }

  /** @return motivo estable */
  public Reason reason() {
    return failureReason;
  }
}
