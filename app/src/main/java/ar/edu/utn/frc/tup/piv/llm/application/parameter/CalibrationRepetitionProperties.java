package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Repeticiones por caso de una corrida de calibración
 * (`llm.calibration.repetitions`). Cada caso se evalúa N veces con semillas
 * distintas y el veredicto usa la mediana por dimensión; cada repetición cuesta
 * una llamada al proveedor.
 * @param repetitions cantidad de evaluaciones por caso, entre 1 y 5 */
@ConfigurationProperties(prefix = "llm.calibration")
public record CalibrationRepetitionProperties(@DefaultValue("3") int repetitions) {

  /** Cantidad mínima de repeticiones por caso. */
  private static final int MIN_REPETITIONS = 1;
  /** Cantidad máxima de repeticiones por caso. */
  private static final int MAX_REPETITIONS = 5;

  /** Rechaza una cantidad de repeticiones fuera de 1-5. */
  public CalibrationRepetitionProperties {
    if (repetitions < MIN_REPETITIONS || repetitions > MAX_REPETITIONS) {
      throw new IllegalArgumentException("llm.calibration.repetitions debe estar entre 1 y 5");
    }
  }
}
