package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationThresholds;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Provides aggregate calibration evidence without exposing provider content.
 */
@Service
public final class CalibrationMetricsService {
  /** Metrics persistence boundary. */
  private final CalibrationMetricsPort metrics;
  /** Umbrales de calibración vigentes. El umbral con el que se juzgó cada
   * corrida no se persiste: se muestra el vigente al consultar, que coincide
   * salvo que la configuración de `llm.calibration.verdict` haya cambiado
   * después de la corrida. */
  private final CalibrationThresholds limits;
  /** Regla con la que se juzgan los casos: la misma que decide la nota, para
   * que la estabilidad que se muestra y la duda que se declara no discrepen. */
  private final StagedScoringRule rule;

  /** @param metricsParam metrics persistence
   * @param limitsParam umbrales de calibración (`llm.calibration.verdict`)
   * @param repetitionsParam repeticiones y umbral de inestabilidad */
  public CalibrationMetricsService(CalibrationMetricsPort metricsParam,
      CalibrationThresholds limitsParam, CalibrationRepetitionProperties repetitionsParam) {
    this(metricsParam, limitsParam, repetitionsParam, null);
  }

  /** @param metricsParam metrics persistence
   * @param limitsParam umbrales de calibración (`llm.calibration.verdict`)
   * @param repetitionsParam repeticiones y umbral de inestabilidad
   * @param stagedParam regla escalonada configurada, o nulo para el modo fijo */
  @org.springframework.beans.factory.annotation.Autowired
  public CalibrationMetricsService(CalibrationMetricsPort metricsParam,
      CalibrationThresholds limitsParam, CalibrationRepetitionProperties repetitionsParam,
      StagedScoringProperties stagedParam) {
    metrics = metricsParam;
    limits = limitsParam;
    rule = stagedParam == null
        ? StagedScoringRule.fixed(repetitionsParam.repetitions(), repetitionsParam.unstableSpread())
        : stagedParam.toRule(repetitionsParam.unstableSpread());
  }

  /** Reads safe metrics.
   * @param runId calibration run
   * @return safe metrics */
  public List<CalibrationMetric> find(UUID runId) {
    return List.copyOf(metrics.findByRun(runId));
  }

  /** Reads metrics only after proving run ownership.
   * @param courseId owning course
   * @param runId calibration run
   * @return safe metrics
   */
  public List<CalibrationMetric> find(UUID courseId, UUID runId) {
    if (!metrics.belongsToCourse(courseId, runId)) {
      throw resourceNotFound(runId);
    }
    return find(runId);
  }

  /** Reads per-dimension errors of a run once its ownership is proven.
   * @param courseId owning course
   * @param runId calibration run
   * @return one item per case and dimension, with the current calibration limit
   */
  public List<DimensionMetric> findDimensions(UUID courseId, UUID runId) {
    if (!metrics.belongsToCourse(courseId, runId)) {
      throw resourceNotFound(runId);
    }
    BigDecimal limit = BigDecimal.valueOf(limits.current(courseId).dimension());
    return metrics.findDimensionsByRun(runId).stream()
        .map(item -> new DimensionMetric(item.runId(), item.caseId(), item.dimension(),
            item.humanScore(), item.modelScore(), item.absoluteError(), limit,
            rule.isDoubtful(item.repetitions()), item.team()))
        .toList();
  }

  /** Reads per-dimension errors of an institutional run, whose limit is the
   * platform one. A run that is not institutional is not found.
   * @param runId institutional calibration run
   * @return one item per case and dimension, with the platform calibration
   *     limit */
  public List<DimensionMetric> findPlatformDimensions(UUID runId) {
    requirePlatformRun(runId);
    BigDecimal limit = BigDecimal.valueOf(limits.forInstitutionalRun().dimension());
    return metrics.findDimensionsByRun(runId).stream()
        .map(item -> new DimensionMetric(item.runId(), item.caseId(), item.dimension(),
            item.humanScore(), item.modelScore(), item.absoluteError(), limit,
            rule.isDoubtful(item.repetitions()), item.team()))
        .toList();
  }

  /** Equipo que certificó una corrida del curso.
   * @param courseId owning course
   * @param runId calibration run
   * @return el equipo; vacío si la corrida no usó equipo */
  public java.util.Optional<ar.edu.utn.frc.tup.piv.llm.domain.calibration.TeamSummary> findTeam(UUID courseId,
      UUID runId) {
    if (!metrics.belongsToCourse(courseId, runId)) {
      throw resourceNotFound(runId);
    }
    return metrics.findTeam(runId);
  }

  /** Efecto del paquete docente medido en una corrida del curso.
   * @param courseId owning course
   * @param runId calibration run
   * @return el efecto; vacío si la corrida no lo midió */
  public java.util.Optional<ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Result> findEffect(UUID courseId,
      UUID runId) {
    if (!metrics.belongsToCourse(courseId, runId)) {
      throw resourceNotFound(runId);
    }
    return metrics.findEffect(runId);
  }

  /** Reads the safe metrics of an institutional run.
   * @param runId institutional calibration run
   * @return safe metrics
   */
  public List<CalibrationMetric> findPlatform(UUID runId) {
    requirePlatformRun(runId);
    return find(runId);
  }

  private void requirePlatformRun(UUID runId) {
    if (!metrics.isPlatformRun(runId)) {
      throw resourceNotFound(runId);
    }
  }

  private static CodedException resourceNotFound(UUID runId) {
    return new CodedException(
        CatalogCodes.CALIBRATION_RESOURCE_NOT_FOUND,
        "Calibration resource not found",
        Map.of("runId", runId.toString()));
  }
}
