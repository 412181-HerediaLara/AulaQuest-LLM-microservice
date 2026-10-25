package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Provides aggregate calibration evidence without exposing provider content. */
@Service
public final class CalibrationMetricsService {
  /** Metrics persistence boundary. */
  private final CalibrationMetricsPort metrics;

  /** @param metricsParam metrics persistence */
  public CalibrationMetricsService(CalibrationMetricsPort metricsParam) {
    metrics = metricsParam;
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
   * @return one item per case and dimension
   */
  public List<DimensionMetric> findDimensions(UUID courseId, UUID runId) {
    if (!metrics.belongsToCourse(courseId, runId)) {
      throw resourceNotFound(runId);
    }
    return List.copyOf(metrics.findDimensionsByRun(runId));
  }

  private static CodedException resourceNotFound(UUID runId) {
    return new CodedException(
        CatalogCodes.CALIBRATION_RESOURCE_NOT_FOUND,
        "Calibration resource not found",
        Map.of("runId", runId.toString()));
  }
}
