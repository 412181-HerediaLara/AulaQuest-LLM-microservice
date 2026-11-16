package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Tiempos de una corrida de calibración (`llm.calibration`): el timeout de
 * cada llamada al proveedor y el tope de tiempo de toda la corrida. El tope es
 * una red contra corridas colgadas; al superarlo no se invocan más casos y la
 * corrida falla.
 * @param callTimeoutMs timeout de cada llamada al proveedor, en milisegundos,
 *     entre 1000 y 120000
 * @param timeBudgetMs tope de tiempo de la corrida desde la primera llamada, en
 *     milisegundos, entre 60000 y 3600000 */
@ConfigurationProperties(prefix = "llm.calibration")
public record CalibrationTimingProperties(
    @DefaultValue("30000") int callTimeoutMs,
    @DefaultValue("600000") long timeBudgetMs) {

  /** Timeout por llamada mínimo permitido, en milisegundos. */
  private static final int MIN_CALL_TIMEOUT_MS = 1_000;
  /** Timeout por llamada máximo permitido, en milisegundos. */
  private static final int MAX_CALL_TIMEOUT_MS = 120_000;
  /** Tope de la corrida mínimo permitido, en milisegundos. */
  private static final long MIN_TIME_BUDGET_MS = 60_000L;
  /** Tope de la corrida máximo permitido, en milisegundos. */
  private static final long MAX_TIME_BUDGET_MS = 3_600_000L;
  /** Timeout por llamada por defecto, en milisegundos (30 s). */
  private static final int DEFAULT_CALL_TIMEOUT_MS = 30_000;
  /** Tope de la corrida por defecto, en milisegundos (10 min). */
  private static final long DEFAULT_TIME_BUDGET_MS = 600_000L;

  /** Rechaza valores fuera de rango para el timeout por llamada y el tope de la
   * corrida. */
  public CalibrationTimingProperties {
    if (callTimeoutMs < MIN_CALL_TIMEOUT_MS || callTimeoutMs > MAX_CALL_TIMEOUT_MS) {
      throw new IllegalArgumentException("llm.calibration.call-timeout-ms debe estar entre 1000 y 120000");
    }
    if (timeBudgetMs < MIN_TIME_BUDGET_MS || timeBudgetMs > MAX_TIME_BUDGET_MS) {
      throw new IllegalArgumentException("llm.calibration.time-budget-ms debe estar entre 60000 y 3600000");
    }
  }

  /** @return los valores por defecto: 30 s por llamada y 10 min por corrida */
  public static CalibrationTimingProperties defaults() {
    return new CalibrationTimingProperties(DEFAULT_CALL_TIMEOUT_MS, DEFAULT_TIME_BUDGET_MS);
  }

  /** @return timeout de cada llamada al proveedor */
  public Duration callTimeout() {
    return Duration.ofMillis(callTimeoutMs);
  }

  /** @return tope de tiempo de la corrida */
  public Duration timeBudget() {
    return Duration.ofMillis(timeBudgetMs);
  }
}
