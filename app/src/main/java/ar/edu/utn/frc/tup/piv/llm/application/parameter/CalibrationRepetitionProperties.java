package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Repeticiones por caso de calibración (`llm.calibration`).
 * @param repetitions evaluaciones por caso, entre 1 y 5
 * @param unstableSpread dispersión máxima en puntos antes de marcar inestable
 * @param parallelRepetitions repeticiones simultáneas por caso, 1 a 5
 * @param maxOutputTokens tope de tokens de salida por llamada, 512 a 16384
 * @param parallelCases casos que se evalúan a la vez, 1 a 10 */
@ConfigurationProperties(prefix = "llm.calibration")
public record CalibrationRepetitionProperties(
    @DefaultValue("5") int repetitions, @DefaultValue("15") int unstableSpread,
    @DefaultValue("5") int parallelRepetitions, @DefaultValue("4096") int maxOutputTokens,
    @DefaultValue("5") int parallelCases) {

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
  private static final int DEFAULT_PARALLEL = 5;

  /** Mínimo de casos simultáneos. */
  private static final int MIN_PARALLEL_CASES = 1;
  /** Máximo de casos simultáneos. */
  private static final int MAX_PARALLEL_CASES = 10;
  /** Casos simultáneos por defecto. */
  private static final int DEFAULT_PARALLEL_CASES = 5;

  /** Tope de tokens de salida mínimo permitido. */
  private static final int MIN_OUTPUT_TOKENS = 512;
  /** Tope de tokens de salida máximo permitido. */
  private static final int MAX_OUTPUT_TOKENS = 16_384;
  /** Tope de tokens de salida por defecto. */
  private static final int DEFAULT_OUTPUT_TOKENS = 4096;

  /** Con la dispersión y el paralelismo por defecto.
   * @param repetitionCount cantidad de evaluaciones por caso, entre 1 y 5 */
  public CalibrationRepetitionProperties(int repetitionCount) {
    this(repetitionCount, DEFAULT_SPREAD, DEFAULT_PARALLEL, DEFAULT_OUTPUT_TOKENS, DEFAULT_PARALLEL_CASES);
  }

  /** Con el paralelismo por defecto.
   * @param repetitionCount cantidad de evaluaciones por caso, entre 1 y 5
   * @param spread dispersión máxima tolerada, entre 1 y 100 */
  public CalibrationRepetitionProperties(int repetitionCount, int spread) {
    this(repetitionCount, spread, DEFAULT_PARALLEL, DEFAULT_OUTPUT_TOKENS, DEFAULT_PARALLEL_CASES);
  }

  /** Con el tope de tokens de salida por defecto.
   * @param repetitionCount cantidad de evaluaciones por caso, entre 1 y 5
   * @param spread dispersión máxima tolerada, entre 1 y 100
   * @param parallel repeticiones simultáneas por caso, entre 1 y 5 */
  public CalibrationRepetitionProperties(int repetitionCount, int spread, int parallel) {
    this(repetitionCount, spread, parallel, DEFAULT_OUTPUT_TOKENS, DEFAULT_PARALLEL_CASES);
  }

  /** Con los casos simultáneos por defecto.
   * @param repetitionCount cantidad de evaluaciones por caso, entre 1 y 5
   * @param spread dispersión máxima tolerada, entre 1 y 100
   * @param parallel repeticiones simultáneas por caso, entre 1 y 5
   * @param outputTokens tope de tokens de salida, entre 512 y 16384 */
  public CalibrationRepetitionProperties(int repetitionCount, int spread, int parallel, int outputTokens) {
    this(repetitionCount, spread, parallel, outputTokens, DEFAULT_PARALLEL_CASES);
  }

  /** Rechaza valores fuera de rango.
   * @param repetitions cantidad de evaluaciones por caso
   * @param unstableSpread dispersión máxima tolerada
   * @param parallelRepetitions repeticiones simultáneas por caso
   * @param maxOutputTokens tope de tokens de salida, entre 512 y 16384
   * @param parallelCases casos simultáneos de la corrida, entre 1 y 10 */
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
    if (parallelCases < MIN_PARALLEL_CASES || parallelCases > MAX_PARALLEL_CASES) {
      throw new IllegalArgumentException("llm.calibration.parallel-cases debe estar entre 1 y 10");
    }
    if (maxOutputTokens < MIN_OUTPUT_TOKENS || maxOutputTokens > MAX_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.calibration.max-output-tokens debe estar entre 512 y 16384");
    }
  }
}
