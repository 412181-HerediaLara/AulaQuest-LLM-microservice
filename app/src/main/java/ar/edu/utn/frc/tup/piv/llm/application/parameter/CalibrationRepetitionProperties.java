package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Repeticiones por caso de calibración (`llm.calibration`).
 * @param repetitions evaluaciones por caso, entre 1 y 5
 * @param unstableSpread dispersión máxima en puntos antes de marcar inestable
 * @param parallelRepetitions repeticiones simultáneas por caso, 1 a 5 */
@ConfigurationProperties(prefix = "llm.calibration")
public record CalibrationRepetitionProperties(
    @DefaultValue("3") int repetitions, @DefaultValue("15") int unstableSpread,
    @DefaultValue("3") int parallelRepetitions) {

  /** Cantidad mínima de repeticiones por caso. */
  private static final int MIN_REPETITIONS = 1;
  /** Cantidad máxima de repeticiones por caso. */
  private static final int MAX_REPETITIONS = 5;

  /** Dispersión mínima configurable, en puntos. */
  private static final int MIN_SPREAD = 1;
  /** Dispersión máxima configurable, en puntos. */
  private static final int MAX_SPREAD = 100;
  /** Dispersión por defecto, en puntos. */
  private static final int DEFAULT_SPREAD = 15;

  /** Paralelismo por defecto de las repeticiones de un caso. */
  private static final int DEFAULT_PARALLEL = 3;

  /** Con la dispersión y el paralelismo por defecto.
   * @param repetitionCount cantidad de evaluaciones por caso, entre 1 y 5 */
  public CalibrationRepetitionProperties(int repetitionCount) {
    this(repetitionCount, DEFAULT_SPREAD, DEFAULT_PARALLEL);
  }

  /** Con el paralelismo por defecto.
   * @param repetitionCount cantidad de evaluaciones por caso, entre 1 y 5
   * @param spread dispersión máxima tolerada, entre 1 y 100 */
  public CalibrationRepetitionProperties(int repetitionCount, int spread) {
    this(repetitionCount, spread, DEFAULT_PARALLEL);
  }

  /** Rechaza repeticiones o paralelismo fuera de 1-5 o una dispersión fuera de
   * 1-100.
   * @param repetitions cantidad de evaluaciones por caso
   * @param unstableSpread dispersión máxima tolerada
   * @param parallelRepetitions repeticiones simultáneas por caso */
  @ConstructorBinding
  public CalibrationRepetitionProperties {
    if (repetitions < MIN_REPETITIONS || repetitions > MAX_REPETITIONS) {
      throw new IllegalArgumentException("llm.calibration.repetitions debe estar entre 1 y 5");
    }
    if (unstableSpread < MIN_SPREAD || unstableSpread > MAX_SPREAD) {
      throw new IllegalArgumentException("llm.calibration.unstable-spread debe estar entre 1 y 100");
    }
    if (parallelRepetitions < MIN_REPETITIONS || parallelRepetitions > MAX_REPETITIONS) {
      throw new IllegalArgumentException("llm.calibration.parallel-repetitions debe estar entre 1 y 5");
    }
  }
}
