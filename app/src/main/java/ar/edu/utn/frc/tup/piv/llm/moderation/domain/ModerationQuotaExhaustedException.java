package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** El proveedor no se llamó porque la moderación se quedó sin cuota (presupuesto
 * del día agotado). No es un corte pasajero: el Round Robin lo cuenta como IA
 * fuera de servicio y la decisión pasa a los detectores deterministas. */
public class ModerationQuotaExhaustedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param cause corte del gateway, sin texto del alumno */
  public ModerationQuotaExhaustedException(Throwable cause) {
    super("La moderación se quedó sin cuota", cause);
  }
}
