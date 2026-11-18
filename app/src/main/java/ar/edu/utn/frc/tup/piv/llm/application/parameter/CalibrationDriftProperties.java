package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDrift;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Deriva del evaluador (`llm.calibration.drift`). El umbral de la nota
 * final es el del veredicto (`verdict.max-mean-error`).
 * @param enabled si se mide la deriva
 * @param windowSize últimas correcciones por corrida, 1 a 1000
 * @param minSamples mínimo de correcciones para concluir, 1 a la ventana
 * @param maxDimensionMeanError media máxima de una dimensión, 0-100 */
@ConfigurationProperties(prefix = "llm.calibration.drift")
public record CalibrationDriftProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("20") int windowSize,
    @DefaultValue("10") int minSamples,
    @DefaultValue("20") BigDecimal maxDimensionMeanError) {
  /** Tope de la ventana. */
  private static final int MAX_WINDOW = 1000;
  /** Máximo de un umbral en puntos. */
  private static final BigDecimal MAX_POINTS = BigDecimal.valueOf(100);

  /** Rechaza valores fuera de rango. */
  @ConstructorBinding
  public CalibrationDriftProperties {
    if (windowSize < 1 || windowSize > MAX_WINDOW) {
      throw new IllegalArgumentException("llm.calibration.drift.window-size debe estar entre 1 y 1000");
    }
    if (minSamples < 1 || minSamples > windowSize) {
      throw new IllegalArgumentException(
          "llm.calibration.drift.min-samples debe estar entre 1 y la ventana");
    }
    if (maxDimensionMeanError == null || maxDimensionMeanError.signum() < 0
        || maxDimensionMeanError.compareTo(MAX_POINTS) > 0) {
      throw new IllegalArgumentException(
          "llm.calibration.drift.max-dimension-mean-error debe estar entre 0 y 100");
    }
  }

  /** @param maxMeanError media máxima de la nota final (la del veredicto)
   * @return los umbrales de dominio */
  public CalibrationDrift.Thresholds thresholds(BigDecimal maxMeanError) {
    return new CalibrationDrift.Thresholds(windowSize, minSamples, maxMeanError, maxDimensionMeanError);
  }
}
