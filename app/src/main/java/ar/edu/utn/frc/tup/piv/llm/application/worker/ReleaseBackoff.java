package ar.edu.utn.frc.tup.piv.llm.application.worker;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

// Vive en memoria: si el proceso reinicia, la duda se reintenta enseguida,
// que es lo correcto.
/** Espera exponencial de las liberaciones que fallan, por intento. */
final class ReleaseBackoff {
  /** Desplazamiento máximo del doblado: con más ya está en el máximo. */
  private static final int MAX_SHIFT = 20;

  /** Primera espera. */
  private final Duration base;
  /** Espera máxima. */
  private final Duration max;
  /** Fallas seguidas que piden alarma. */
  private final int alarmAfter;
  /** Intentos que fallan. */
  private final Map<UUID, Failing> failing = new ConcurrentHashMap<>();

  /** Falla seguida de un intento.
   * @param failures cuántas veces falló seguidas
   * @param retryAt cuándo se reintenta */
  private record Failing(int failures, Instant retryAt) { }

  ReleaseBackoff(Duration baseParam, Duration maxParam, int alarmAfterParam) {
    this.base = baseParam;
    this.max = maxParam;
    this.alarmAfter = alarmAfterParam;
  }

  /** @param now instante actual
   * @return intentos que todavía esperan para reintentarse */
  Set<UUID> waiting(Instant now) {
    return failing.entrySet().stream()
        .filter(entry -> entry.getValue().retryAt().isAfter(now))
        .map(Map.Entry::getKey)
        .collect(Collectors.toSet());
  }

  /** Registra una falla y programa el reintento.
   * @param attemptId intento que falló
   * @param now instante de la falla
   * @return fallas seguidas de ese intento, contada la actual */
  int failed(UUID attemptId, Instant now) {
    Failing previous = failing.get(attemptId);
    int failures = previous == null ? 1 : previous.failures() + 1;
    failing.put(attemptId, new Failing(failures, now.plus(delay(failures))));
    return failures;
  }

  /** @param attemptId intento liberado o que ya no estaba vencido */
  void succeeded(UUID attemptId) {
    failing.remove(attemptId);
  }

  /** Olvida a los intentos cuya espera terminó y que ya no están vencidos.
   * @param now instante actual
   * @param stillDue intentos que esta pasada encontró vencidos */
  void forgetResolved(Instant now, Set<UUID> stillDue) {
    failing.entrySet().removeIf(
        entry -> !entry.getValue().retryAt().isAfter(now) && !stillDue.contains(entry.getKey()));
  }

  /** @param failures fallas seguidas de un intento
   * @return si ya piden alarma */
  boolean isAlarmed(int failures) {
    return failures >= alarmAfter;
  }

  /** @return cuántos intentos piden alarma */
  long alarmedCount() {
    return failing.values().stream().filter(value -> isAlarmed(value.failures())).count();
  }

  // base * 2^(fallas-1), sin desbordar: tras unas pocas ya está en el máximo.
  private Duration delay(int failures) {
    Duration wait = base.multipliedBy(1L << Math.min(failures - 1, MAX_SHIFT));
    return wait.compareTo(max) > 0 ? max : wait;
  }
}
