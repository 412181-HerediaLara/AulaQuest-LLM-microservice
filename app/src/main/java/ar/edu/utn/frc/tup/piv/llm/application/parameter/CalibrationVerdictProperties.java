package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Umbrales propios de llm-service con los que una corrida de calibración
 * aprueba (veredicto D, `llm.calibration.verdict`). Reemplazan al PAR-14 de
 * Backoffice.
 * @param maxMeanError MAE máximo de la nota final por caso, en puntos 0-100
 * @param maxCaseFinalError mayor desvío permitido de la nota final de un caso,
 *     en puntos 0-100
 * @param maxDimensionError mayor error permitido en una dimensión, en puntos
 *     0-100 */
@ConfigurationProperties(prefix = "llm.calibration.verdict")
public record CalibrationVerdictProperties(
    @DefaultValue("5") BigDecimal maxMeanError,
    @DefaultValue("10") int maxCaseFinalError,
    @DefaultValue("20") int maxDimensionError) {

  /** Valor mínimo permitido para cada umbral. */
  private static final int MIN_POINTS = 0;
  /** Valor máximo permitido para cada umbral. */
  private static final int MAX_POINTS = 100;
  /** Umbral de MAE por defecto, si no se configura. */
  private static final BigDecimal DEFAULT_MEAN_ERROR = BigDecimal.valueOf(5);

  /** Rechaza umbrales fuera de 0-100 y completa el MAE si no viene. */
  public CalibrationVerdictProperties {
    maxMeanError = maxMeanError == null ? DEFAULT_MEAN_ERROR : maxMeanError;
    if (maxMeanError.signum() < MIN_POINTS || maxMeanError.compareTo(BigDecimal.valueOf(MAX_POINTS)) > 0) {
      throw new IllegalArgumentException("llm.calibration.verdict.max-mean-error debe estar entre 0 y 100");
    }
    if (maxCaseFinalError < MIN_POINTS || maxCaseFinalError > MAX_POINTS) {
      throw new IllegalArgumentException("llm.calibration.verdict.max-case-final-error debe estar entre 0 y 100");
    }
    if (maxDimensionError < MIN_POINTS || maxDimensionError > MAX_POINTS) {
      throw new IllegalArgumentException("llm.calibration.verdict.max-dimension-error debe estar entre 0 y 100");
    }
  }

  /** @return los umbrales con los que se juzga cada corrida */
  public CalibrationMetrics.Thresholds thresholds() {
    return new CalibrationMetrics.Thresholds(maxMeanError, maxCaseFinalError, maxDimensionError);
  }
}
