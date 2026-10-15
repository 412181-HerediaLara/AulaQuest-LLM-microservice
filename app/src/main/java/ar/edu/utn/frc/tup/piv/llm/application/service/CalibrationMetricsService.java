package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationMetric;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.DimensionMetric;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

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
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Calibration resource not found");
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
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Calibration resource not found");
    }
    return List.copyOf(metrics.findDimensionsByRun(runId));
  }
}
