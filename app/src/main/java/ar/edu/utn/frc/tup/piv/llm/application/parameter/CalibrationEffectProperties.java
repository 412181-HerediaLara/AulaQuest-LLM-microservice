package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Efecto del paquete docente (`llm.calibration.effect`): los mismos casos
 * se evalúan también sin el paquete para medir si acerca al evaluador.
 * @param enabled si hace la corrida "sin" (duplica las llamadas)
 * @param tolerance diferencia de distancia, en puntos, que es ruido y se
 *     informa como SIN_EFECTO (0 a 50) */
@ConfigurationProperties(prefix = "llm.calibration.effect")
public record CalibrationEffectProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("0.5") BigDecimal tolerance) {

  /** Mayor tolerancia permitida, en puntos. */
  private static final BigDecimal MAX_TOLERANCE = BigDecimal.valueOf(50);
  /** Tolerancia por defecto, en puntos. */
  private static final BigDecimal DEFAULT_TOLERANCE = new BigDecimal("0.5");

  /** Rechaza una tolerancia fuera de rango. */
  public CalibrationEffectProperties {
    if (tolerance == null || tolerance.signum() < 0 || tolerance.compareTo(MAX_TOLERANCE) > 0) {
      throw new IllegalArgumentException("llm.calibration.effect.tolerance debe estar entre 0 y 50");
    }
  }

  /** @return los valores por defecto: activo, con tolerancia de 0,5 puntos */
  public static CalibrationEffectProperties defaults() {
    return new CalibrationEffectProperties(true, DEFAULT_TOLERANCE);
  }
}
