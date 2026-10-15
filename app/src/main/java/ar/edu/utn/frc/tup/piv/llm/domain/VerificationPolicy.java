package ar.edu.utn.frc.tup.piv.llm.domain;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Política durable para programar verificaciones periódicas de calibración.
 * @param courseCohortId cohorte propietaria de la política
 * @param enabled indica si se programan nuevas verificaciones
 * @param interval intervalo ISO-8601 entre verificaciones
 * @param nextDueAt próximo vencimiento registrado, o {@code null} si no existe
 * @param lastRunAt última ejecución registrada, o {@code null} si no existe */
public record VerificationPolicy(
    UUID courseCohortId,
    boolean enabled,
    Duration interval,
    Instant nextDueAt,
    Instant lastRunAt) {

  /** Intervalo mínimo permitido por la persistencia. */
  private static final Duration MINIMUM_INTERVAL = Duration.ofSeconds(60);
  /** Intervalo máximo permitido por la persistencia. */
  private static final Duration MAXIMUM_INTERVAL = Duration.ofSeconds(31_536_000);

  /** Valida los identificadores y el rango del intervalo.
   * @param courseCohortId cohorte propietaria
   * @param enabled estado de la política
   * @param interval intervalo ISO-8601
   * @param nextDueAt próximo vencimiento
   * @param lastRunAt última ejecución */
  public VerificationPolicy {
    Objects.requireNonNull(courseCohortId, "courseCohortId is required");
    Objects.requireNonNull(interval, "interval is required");
    if (interval.compareTo(MINIMUM_INTERVAL) < 0 || interval.compareTo(MAXIMUM_INTERVAL) > 0) {
      throw new IllegalArgumentException("interval must be between 60 seconds and one year");
    }
  }

  /** Indica si la fecha durable de vencimiento ya pasó según el reloj provisto.
   * @param clock reloj utilizado para evaluar el vencimiento
   * @return {@code true} cuando existe vencimiento y ya ocurrió */
  public boolean isOverdue(Clock clock) {
    Objects.requireNonNull(clock, "clock is required");
    return nextDueAt != null && !nextDueAt.isAfter(clock.instant());
  }

  /** Una política se dispara solo si está habilitada y tiene vencimiento registrado.
   * @param clock reloj utilizado para evaluar el vencimiento
   * @return {@code true} cuando la política habilitada ya venció */
  public boolean shouldTrigger(Clock clock) {
    return enabled && isOverdue(clock);
  }
}
