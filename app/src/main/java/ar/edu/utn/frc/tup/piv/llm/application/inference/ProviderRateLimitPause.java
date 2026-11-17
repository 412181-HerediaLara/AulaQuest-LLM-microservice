package ar.edu.utn.frc.tup.piv.llm.application.inference;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Pausa del despacho cuando el proveedor limita el uso (429): mientras dura,
 * ninguna operación lo llama. La espera crece con cada 429 seguido, hasta un
 * tope, y vuelve al inicio con la primera respuesta de una llamada posterior
 * al último 429. En memoria, una sola para todos los cursos; con base cero
 * no pausa nunca. */
public final class ProviderRateLimitPause {
  /** Tope del exponente, para que el desplazamiento no desborde. */
  private static final int MAX_DOUBLINGS = 16;

  /** Primera espera; cero apaga la pausa. */
  private final Duration base;
  /** Espera máxima. */
  private final Duration maximum;
  /** Reloj de la pausa. */
  private final Clock clock;
  /** Hasta cuándo no se despacha; {@link Instant#MIN} sin pausa. */
  private Instant until = Instant.MIN;
  /** 429 seguidos desde la última respuesta. */
  private int strikes;
  /** Cuándo empezó la pausa vigente; {@link Instant#MIN} sin pausa. */
  private Instant limitedAt = Instant.MIN;

  /** @param baseParam primera espera; cero apaga la pausa
   * @param maximumParam espera máxima
   * @param clockParam reloj de la pausa */
  public ProviderRateLimitPause(Duration baseParam, Duration maximumParam, Clock clockParam) {
    if (baseParam.isNegative() || maximumParam.compareTo(baseParam) < 0) {
      throw new IllegalArgumentException(
          "llm.inference.practical.rate-limit-pause: la base no puede ser negativa ni superar el máximo");
    }
    this.base = baseParam;
    this.maximum = maximumParam;
    this.clock = clockParam;
  }

  /** @return una pausa apagada: nunca frena el despacho */
  public static ProviderRateLimitPause off() {
    return new ProviderRateLimitPause(Duration.ZERO, Duration.ZERO, Clock.systemUTC());
  }

  /** @return si hay que esperar antes de llamar al proveedor */
  public synchronized boolean active() {
    return clock.instant().isBefore(until);
  }

  /** El proveedor limitó el uso. Varias corridas a la vez reciben el mismo
   * 429: mientras la pausa sigue activa, los demás avisos no la alargan.
   * @return cuánto dura la pausa que empieza, o cero si no empezó ninguna */
  public synchronized Duration limited() {
    if (base.isZero() || active()) {
      return Duration.ZERO;
    }
    Duration wait = base.multipliedBy(1L << Math.min(strikes, MAX_DOUBLINGS));
    if (wait.compareTo(maximum) > 0) {
      wait = maximum;
    }
    strikes++;
    limitedAt = clock.instant();
    until = limitedAt.plus(wait);
    return wait;
  }

  /** @return el instante actual, para marcar el comienzo de una llamada */
  public Instant now() {
    return clock.instant();
  }

  /** El proveedor respondió. Una llamada que empezó antes del último 429 no
   * dice nada de la capacidad actual: no borra la pausa ni reinicia la espera.
   * @param callStartedAt instante en que empezó la llamada que respondió */
  public synchronized void recovered(Instant callStartedAt) {
    if (callStartedAt.isBefore(limitedAt)) {
      return;
    }
    strikes = 0;
    until = Instant.MIN;
    limitedAt = Instant.MIN;
  }
}
