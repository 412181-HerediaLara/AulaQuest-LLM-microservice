package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param repetitions evaluaciones por caso, 1 a 5
 * @param unstableSpread dispersión máxima en puntos
 * @param parallelRepetitions repeticiones simultáneas por caso, 1 a 5
 * @param maxOutputTokens tope de salida por llamada, 512 a 16384
 * @param parallelCases casos a la vez, 1 a 10
 * @param reasoningEffort none, low, medium, high o vacío */
@ConfigurationProperties(prefix = "llm.calibration")
public record CalibrationRepetitionProperties(
    @DefaultValue("5") int repetitions, @DefaultValue("20") int unstableSpread,
    @DefaultValue("5") int parallelRepetitions, @DefaultValue("8192") int maxOutputTokens,
    @DefaultValue("1") int parallelCases, @DefaultValue("none") String reasoningEffort) {

  /** Valores admitidos para el esfuerzo de razonamiento. */
  private static final java.util.Set<String> EFFORTS = java.util.Set.of("none", "low", "medium", "high");

  /** Cantidad mínima de repeticiones por caso. */
  private static final int MIN_REPETITIONS = 1;
  /** Cantidad máxima de repeticiones por caso. */
  private static final int MAX_REPETITIONS = 5;

  /** Dispersión mínima configurable, en puntos. */
  private static final int MIN_SPREAD = 1;
  /** Dispersión máxima configurable, en puntos. */
  private static final int MAX_SPREAD = 100;
  /** Dispersión por defecto, en puntos. */
  private static final int DEFAULT_SPREAD = 20;

  /** Paralelismo por defecto de las repeticiones de un caso. */
  private static final int DEFAULT_PARALLEL = 5;

  /** Mínimo de casos simultáneos. */
  private static final int MIN_PARALLEL_CASES = 1;
  /** Máximo de casos simultáneos. */
  private static final int MAX_PARALLEL_CASES = 10;
  /** Casos simultáneos por defecto. */
  private static final int DEFAULT_PARALLEL_CASES = 1;

  /** Tope de tokens de salida mínimo permitido. */
  private static final int MIN_OUTPUT_TOKENS = 512;
  /** Tope de tokens de salida máximo permitido. */
  private static final int MAX_OUTPUT_TOKENS = 16_384;
  /** Tope de tokens de salida por defecto. */
  private static final int DEFAULT_OUTPUT_TOKENS = 8192;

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

  /** Sin esfuerzo de razonamiento: no se manda el parámetro.
   * @param repetitionCount cantidad de evaluaciones por caso, entre 1 y 5
   * @param spread dispersión máxima tolerada, entre 1 y 100
   * @param parallel repeticiones simultáneas por caso, entre 1 y 5
   * @param outputTokens tope de tokens de salida, entre 512 y 16384
   * @param cases casos simultáneos de la corrida, entre 1 y 10 */
  public CalibrationRepetitionProperties(int repetitionCount, int spread, int parallel, int outputTokens, int cases) {
    this(repetitionCount, spread, parallel, outputTokens, cases, null);
  }

  /** @param repetitions evaluaciones por caso
   * @param unstableSpread dispersión máxima tolerada
   * @param parallelRepetitions repeticiones simultáneas
   * @param maxOutputTokens tope de tokens de salida
   * @param parallelCases casos simultáneos
   * @param reasoningEffort none, low, medium, high o vacío */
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
    reasoningEffort = normalizedEffort(reasoningEffort);
    if (maxOutputTokens < MIN_OUTPUT_TOKENS || maxOutputTokens > MAX_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("llm.calibration.max-output-tokens debe estar entre 512 y 16384");
    }
  }

  private static String normalizedEffort(String raw) {
    String trimmed = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT);
    if (trimmed.isEmpty()) {
      return null;
    }
    if (!EFFORTS.contains(trimmed)) {
      throw new IllegalArgumentException(
          "llm.calibration.reasoning-effort debe ser none, low, medium, high o vacío");
    }
    return trimmed;
  }
}
