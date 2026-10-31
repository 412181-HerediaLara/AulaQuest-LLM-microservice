package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ConnectionTestRateLimitedException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

// "Probar conexión" pide el catálogo del proveedor con la key y la URL que
// manda
// el usuario: sin un tope, se puede usar para golpear a un proveedor (o probar
// keys ajenas) en ráfaga. Ventana deslizante de un minuto por usuario, en
// memoria: alcanza con una réplica y no necesita tabla.
/** Tope de "Probar conexión" por usuario y por minuto (HU 10087). */
@Service
public class ConnectionTestRateLimiter {
  /** Ventana del tope. */
  private static final Duration WINDOW = Duration.ofMinutes(1);

  /** Pruebas recientes de cada usuario. */
  private final Map<String, Deque<Instant>> recent = new ConcurrentHashMap<>();

  /** Pruebas permitidas por usuario en la ventana. */
  private final int maxPerMinute;

  /** Reloj UTC. */
  private final Clock clock;

  /** @param maxPerMinuteParam pruebas por minuto; 0 o menos apaga el tope
   * @param clockParam reloj UTC */
  public ConnectionTestRateLimiter(
      @Value("${llm.providers.connection-test.max-per-minute:10}") int maxPerMinuteParam, Clock clockParam) {
    this.maxPerMinute = maxPerMinuteParam;
    this.clock = clockParam;
  }

  /** Cuenta una prueba del usuario, o la rechaza si ya llegó al tope.
   * @param caller usuario o servicio que prueba
   * @throws ConnectionTestRateLimitedException si se pasó del tope */
  public void acquire(String caller) {
    if (maxPerMinute <= 0) {
      return;
    }
    Instant now = clock.instant();
    Deque<Instant> times = recent.computeIfAbsent(caller, key -> new ArrayDeque<>());
    synchronized (times) {
      while (!times.isEmpty() && !times.peekFirst().isAfter(now.minus(WINDOW))) {
        times.pollFirst();
      }
      if (times.size() >= maxPerMinute) {
        long wait = Duration.between(now, times.peekFirst().plus(WINDOW)).toSeconds() + 1;
        throw new ConnectionTestRateLimitedException(wait);
      }
      times.addLast(now);
    }
  }
}
