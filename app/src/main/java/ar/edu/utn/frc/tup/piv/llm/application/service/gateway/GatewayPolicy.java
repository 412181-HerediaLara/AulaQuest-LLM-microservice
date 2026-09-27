package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import java.time.Duration;

/** Política de resiliencia del AI Gateway (EP-02·H03): reintentos y circuit.
 * @param maxAttempts intentos máximos por llamada (incluyendo el primero)
 * @param backoff espera entre reintentos
 * @param breakerMinCalls llamadas mínimas antes de que el breaker evalúe
 * @param breakerFailureRate tasa de fallos (%) que abre el breaker
 * @param breakerOpenWait tiempo que el breaker permanece abierto antes */
public record GatewayPolicy(
    int maxAttempts,
    Duration backoff,
    int breakerMinCalls,
    float breakerFailureRate,
    Duration breakerOpenWait) {

  /** Intentos máximos por defecto. */
  static final int DEFAULT_MAX_ATTEMPTS = 3;
  /** Backoff por defecto entre reintentos, en milisegundos. */
  static final int DEFAULT_BACKOFF_MS = 200;
  /** Llamadas mínimas por defecto antes de evaluar el breaker. */
  static final int DEFAULT_BREAKER_MIN_CALLS = 5;
  /** Tasa de fallos (%) por defecto que abre el breaker. */
  static final float DEFAULT_BREAKER_FAILURE_RATE = 50f;
  /** Segundos por defecto en estado abierto antes de volver a probar. */
  static final int DEFAULT_BREAKER_OPEN_WAIT_SECONDS = 30;
  /** Tasa de fallos usada por {@link #disabled()}: nunca se llega a abrir el
   * breaker. */
  private static final float DISABLED_BREAKER_FAILURE_RATE = 100f;

  /** @return política con los valores por defecto de la plataforma */
  public static GatewayPolicy defaults() {
    return new GatewayPolicy(
        DEFAULT_MAX_ATTEMPTS,
        Duration.ofMillis(DEFAULT_BACKOFF_MS),
        DEFAULT_BREAKER_MIN_CALLS,
        DEFAULT_BREAKER_FAILURE_RATE,
        Duration.ofSeconds(DEFAULT_BREAKER_OPEN_WAIT_SECONDS));
  }

  /** Sin reintentos ni breaker: comportamiento previo a H03, usado por los
   * constructores legacy. */
  public static GatewayPolicy disabled() {
    return new GatewayPolicy(
        1, Duration.ZERO, Integer.MAX_VALUE, DISABLED_BREAKER_FAILURE_RATE, Duration.ofSeconds(1));
  }

  /** @return true si el breaker está activo (no es {@link #disabled()}) */
  public boolean breakerEnabled() {
    return breakerMinCalls != Integer.MAX_VALUE;
  }
}
