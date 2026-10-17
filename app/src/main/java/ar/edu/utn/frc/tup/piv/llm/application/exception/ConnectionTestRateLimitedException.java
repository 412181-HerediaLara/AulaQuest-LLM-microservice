package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** Se pasó el máximo de "Probar conexión" por minuto (HU 10087). */
public class ConnectionTestRateLimitedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Segundos hasta que vuelva a haber lugar en la ventana. */
  private final long waitSeconds;

  /** @param retryAfterSecondsParam segundos a esperar, al menos 1 */
  public ConnectionTestRateLimitedException(long retryAfterSecondsParam) {
    super("Probaste demasiadas conexiones seguidas. Esperá un momento y volvé a probar.");
    this.waitSeconds = Math.max(1, retryAfterSecondsParam);
  }

  /** @return segundos a esperar */
  public long retryAfterSeconds() {
    return waitSeconds;
  }
}
