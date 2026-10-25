package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Provides aggregate calibration evidence without exposing provider content. */
@Service
public final class CalibrationMetricsService {
  /** Metrics persistence boundary. */
  private final CalibrationMetricsPort metrics;
  /** PAR-14 vigente. El umbral con el que se juzgó cada corrida no se persiste:
   * se muestra el vigente al consultar, que coincide salvo que PAR-14 haya
   * cambiado después de la corrida. */
  private final Par14Thresholds limits;

  /** @param metricsParam metrics persistence */
  public CalibrationMetricsService(CalibrationMetricsPort metricsParam) {
    this(metricsParam, new Par14Thresholds());
  }

  /** @param metricsParam metrics persistence
   * @param limitsParam umbrales de PAR-14 */
  @Autowired
  public CalibrationMetricsService(CalibrationMetricsPort metricsParam,
      Par14Thresholds limitsParam) {
    metrics = metricsParam;
    limits = limitsParam;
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
   * @return one item per case and dimension, with the current PAR-14 limit
   */
  public List<DimensionMetric> findDimensions(UUID courseId, UUID runId) {
    if (!metrics.belongsToCourse(courseId, runId)) {
      throw resourceNotFound(runId);
    }
    BigDecimal limit = BigDecimal.valueOf(limits.current().dimension());
    return metrics.findDimensionsByRun(runId).stream()
        .map(item -> new DimensionMetric(item.runId(), item.caseId(), item.dimension(),
            item.humanScore(), item.modelScore(), item.absoluteError(), limit))
        .toList();
  }

  private static CodedException resourceNotFound(UUID runId) {
    return new CodedException(
        CatalogCodes.CALIBRATION_RESOURCE_NOT_FOUND,
        "Calibration resource not found",
        Map.of("runId", runId.toString()));
  }
}
