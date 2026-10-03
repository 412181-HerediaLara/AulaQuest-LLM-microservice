package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.time.Duration;

/**
 * Política de reintentos del trabajo de generación.
 *
 * @param maxAttempts intentos totales antes de dejar el pedido fallido
 * @param baseDelay espera tras el primer fallo; se duplica en cada intento
 * @param maxRunning tiempo máximo de un intento antes de darlo por muerto
 */
public record RetryPolicy(int maxAttempts, Duration baseDelay, Duration maxRunning) {

  /** Mínimo de intentos admitido. */
  private static final int MIN_ATTEMPTS = 1;
  /** Tope del exponente para que la espera no desborde. */
  private static final int MAX_DOUBLINGS = 16;

  /** Exige valores positivos. */
  public RetryPolicy {
    if (maxAttempts < MIN_ATTEMPTS) {
      throw new IllegalArgumentException("maxAttempts debe ser al menos 1");
    }
    if (baseDelay == null || baseDelay.isNegative() || baseDelay.isZero()) {
      throw new IllegalArgumentException("baseDelay debe ser positivo");
    }
    if (maxRunning == null || maxRunning.isNegative() || maxRunning.isZero()) {
      throw new IllegalArgumentException("maxRunning debe ser positivo");
    }
  }

  /**
   * Espera antes del próximo intento.
   *
   * @param attempts intentos ya hechos, al menos 1
   * @return {@code baseDelay} duplicado una vez por cada intento anterior al último
   */
  public Duration delayAfter(int attempts) {
    int doublings = Math.min(Math.max(attempts - 1, 0), MAX_DOUBLINGS);
    return baseDelay.multipliedBy(1L << doublings);
  }

  /**
   * Si con estos intentos ya no corresponde reintentar.
   *
   * @param attempts intentos ya hechos
   * @return verdadero si alcanzó el máximo
   */
  public boolean isExhausted(int attempts) {
    return attempts >= maxAttempts;
  }
}
