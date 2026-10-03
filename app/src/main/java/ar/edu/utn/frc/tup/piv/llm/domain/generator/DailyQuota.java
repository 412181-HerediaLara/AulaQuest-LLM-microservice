package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Cupo diario de pedidos de generación de un docente en un curso-cohorte. El
 * día es el día UTC: el cupo se renueva a la medianoche UTC.
 *
 * @param limit pedidos aceptados por día, al menos 1
 */
public record DailyQuota(int limit) {

  /** Mínimo de pedidos por día admitido. */
  private static final int MIN_LIMIT = 1;

  /** Exige un límite positivo. */
  public DailyQuota {
    if (limit < MIN_LIMIT) {
      throw new IllegalArgumentException("El cupo diario debe ser al menos 1");
    }
  }

  /**
   * Si con los pedidos ya aceptados hoy no se puede aceptar otro.
   *
   * @param used pedidos aceptados en el día actual
   * @return verdadero si alcanzó el límite
   */
  public boolean isExhausted(int used) {
    return used >= limit;
  }

  /**
   * Inicio del día UTC al que pertenece el instante.
   *
   * @param now instante actual
   * @return la medianoche UTC anterior o igual a {@code now}
   */
  public Instant windowStart(Instant now) {
    return now.truncatedTo(ChronoUnit.DAYS);
  }

  /**
   * Segundos que faltan para que el cupo se renueve.
   *
   * @param now instante actual
   * @return segundos hasta la próxima medianoche UTC, al menos 1
   */
  public long secondsUntilReset(Instant now) {
    Instant reset = windowStart(now).plus(1, ChronoUnit.DAYS);
    return Math.max(MIN_LIMIT, Duration.between(now, reset).toSeconds());
  }
}
