package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Umbrales del veredicto (`llm.calibration.verdict`), ex PAR-14.
 * @param maxMeanError MAE máximo de la nota final por caso, 0-100
 * @param maxCaseFinalError mayor desvío de nota final de un caso
 * @param maxDimensionError mayor error en una dimensión
 * @param mode por puntos (default) o por acuerdo de nivel
 * @param levels condiciones del modo por niveles */
@ConfigurationProperties(prefix = "llm.calibration.verdict")
public record CalibrationVerdictProperties(
    @DefaultValue("5") BigDecimal maxMeanError,
    @DefaultValue("10") int maxCaseFinalError,
    @DefaultValue("20") int maxDimensionError,
    @DefaultValue("points") Mode mode,
    @DefaultValue Levels levels) {

  /** Valor mínimo permitido para cada umbral. */
  private static final int MIN_POINTS = 0;
  /** Valor máximo permitido para cada umbral. */
  private static final int MAX_POINTS = 100;
  /** Umbral de MAE por defecto, si no se configura. */
  private static final BigDecimal DEFAULT_MEAN_ERROR = BigDecimal.valueOf(5);
  /** Acuerdo de nivel mínimo por defecto. */
  private static final BigDecimal DEFAULT_AGREEMENT = new BigDecimal("0.80");

  /** Umbrales por puntos, el modo de siempre.
   * @param meanParam MAE máximo de la nota final por caso
   * @param caseParam mayor desvío de la nota final de un caso
   * @param dimensionParam mayor error permitido en una dimensión */
  public CalibrationVerdictProperties(BigDecimal meanParam, int caseParam, int dimensionParam) {
    this(meanParam, caseParam, dimensionParam, Mode.POINTS, Levels.defaults());
  }

  /** Rechaza umbrales fuera de 0-100 y completa el MAE si no viene. */
  @ConstructorBinding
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
    var rule = mode == Mode.LEVELS && levels != null
        ? new CalibrationLevels.Rule(levels.minAgreement(), levels.maxLevelDistance(), levels.maxCaseFinalError())
        : null;
    return new CalibrationMetrics.Thresholds(maxMeanError, maxCaseFinalError, maxDimensionError, rule);
  }

  /** Forma de juzgar una corrida. */
  public enum Mode {
    /** Error en puntos contra el docente (veredicto D). */
    POINTS,
    /** Acuerdo del nivel (ancla más cercana) con el docente. */
    LEVELS
  }

  /** Condiciones del modo por niveles (`llm.calibration.verdict.levels`).
   * @param minAgreement acuerdo exacto de nivel mínimo, fracción 0-1
   * @param maxLevelDistance mayor distancia de nivel tolerada en una nota
   * @param maxCaseFinalError mayor desvío de la nota final de un caso, 0-100 */
  public record Levels(
      @DefaultValue("0.80") BigDecimal minAgreement,
      @DefaultValue("1") int maxLevelDistance,
      @DefaultValue("15") int maxCaseFinalError) {
    /** Valor máximo permitido para la distancia de nivel. */
    private static final int MAX_DISTANCE = 10;

    /** Distancia de nivel por defecto. */
    private static final int DEFAULT_DISTANCE = 1;
    /** Desvío de nota final por caso por defecto. */
    private static final int DEFAULT_CASE_ERROR = 15;

    /** @return las condiciones por defecto */
    public static Levels defaults() {
      return new Levels(null, DEFAULT_DISTANCE, DEFAULT_CASE_ERROR);
    }

    /** Rechaza condiciones fuera de rango. */
    public Levels {
      minAgreement = minAgreement == null ? DEFAULT_AGREEMENT : minAgreement;
      if (minAgreement.signum() < MIN_POINTS || minAgreement.compareTo(BigDecimal.ONE) > 0) {
        throw new IllegalArgumentException("llm.calibration.verdict.levels.min-agreement debe estar entre 0 y 1");
      }
      if (maxLevelDistance < MIN_POINTS || maxLevelDistance > MAX_DISTANCE) {
        throw new IllegalArgumentException("llm.calibration.verdict.levels.max-level-distance debe estar entre 0 y 10");
      }
      if (maxCaseFinalError < MIN_POINTS || maxCaseFinalError > MAX_POINTS) {
        throw new IllegalArgumentException(
            "llm.calibration.verdict.levels.max-case-final-error debe estar entre 0 y 100");
      }
    }
  }
}
