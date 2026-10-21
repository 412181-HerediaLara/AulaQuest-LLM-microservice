package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

/** Rechazo público del nuevo recorrido, fuera del fallback pedagógico. */
public final class StudentBudgetRejected extends RuntimeException {
  /** Serialización estándar. */
  private static final long serialVersionUID = 1L;
  /** Clasificación pública, sin credenciales ni importes de otros alumnos. */
  private final Code rejectionCode;

  /** @param code clasificación estable
   * @param cause causa interna, no serializada */
  public StudentBudgetRejected(Code code, Throwable cause) {
    super(code.name(), cause);
    rejectionCode = code;
  }

  /** @return clasificación */
  public Code code() {
    return rejectionCode;
  }

  /** Códigos exclusivos del contrato financiero nuevo. */
  public enum Code {
    /** Sin capacidad o asignación pendiente de bolsa. */
    AI_BALANCE_EXHAUSTED,
    /** Sin precio/destino seguro para el flujo. */
    AI_PRICING_UNAVAILABLE,
    /** No se puede completar la frontera durable. */
    DEPENDENCY_UNAVAILABLE,
    /** Existe una solicitud económica que no autoriza reenvío. */
    OPERATION_UNAVAILABLE
  }
}
