package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import java.time.Instant;

/** La persona agotó sus validaciones previas en ese curso: no puede pedir
 * otra, ni una propuesta, ni confirmar en modo A hasta {@link #blockedUntil()}. */
public class AuthoringBlockedException extends RuntimeException {
  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /** Hasta cuándo dura el bloqueo. */
  private final Instant until;
  /** Segundos que faltan, al menos uno. */
  private final long retryAfter;

  /** @param untilParam hasta cuándo dura
   * @param retryAfterParam segundos que faltan */
  public AuthoringBlockedException(Instant untilParam, long retryAfterParam) {
    super("Demasiadas validaciones previas insuficientes seguidas; esperá para reintentar");
    this.until = untilParam;
    this.retryAfter = retryAfterParam;
  }

  /** @return hasta cuándo dura el bloqueo */
  public Instant blockedUntil() {
    return until;
  }

  /** @return segundos que faltan */
  public long retryAfterSeconds() {
    return retryAfter;
  }
}
