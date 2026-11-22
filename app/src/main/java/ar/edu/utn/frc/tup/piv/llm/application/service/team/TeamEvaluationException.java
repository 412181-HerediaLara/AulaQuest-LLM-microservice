package ar.edu.utn.frc.tup.piv.llm.application.service.team;

/** El equipo no pudo evaluar el intento ahora: A no dejó repeticiones válidas.
 * El llamador lo difiere como siempre: respuesta inválida o modelo caído. */
public final class TeamEvaluationException extends RuntimeException {
  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** Por qué no se pudo evaluar. */
  public enum Kind {
    /** Ninguna respuesta de A cumplió el formato. */
    INVALID_RESPONSE,
    /** El modelo de A no estuvo disponible. */
    UNAVAILABLE
  }

  /** Causa clasificada. */
  private final Kind category;

  /** @param kindParam causa clasificada
   * @param detail detalle seguro del motivo
   * @param cause falla original */
  public TeamEvaluationException(Kind kindParam, String detail, Throwable cause) {
    super(detail, cause);
    this.category = kindParam;
  }

  /** @return causa clasificada */
  public Kind kind() {
    return category;
  }
}
