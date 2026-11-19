package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationPreviewPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Previsualiza el impacto de activar una nueva calibración sin migrar nada
 * todavía. */
@Service
public class CalibrationActivationPreviewService {
  /** Repositorio de asignaciones calibración↔desafío. */
  private final CalibrationActivationPreviewPort r;

  /** Lee el equipo que certificó cada corrida; nulo en los tests sin equipo. */
  private CalibrationMetricsPort metrics;

  /** @param rParam repositorio de asignaciones calibración↔desafío */
  public CalibrationActivationPreviewService(CalibrationActivationPreviewPort rParam) {
    this.r = rParam;
  }

  /** @param metricsParam lectura del equipo certificado por la corrida */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setMetrics(CalibrationMetricsPort metricsParam) {
    this.metrics = metricsParam;
  }

  /** @param next calibración candidata a activar
   * @return el equipo con que se calibró; vacío si no usó equipo. Un equipo
   *     incompleto se informa pero no impide activar */
  public java.util.Optional<ar.edu.utn.frc.tup.piv.llm.domain.calibration.TeamSummary> team(UUID next) {
    return metrics == null ? java.util.Optional.empty() : metrics.findTeam(next);
  }

  /** @param next calibración candidata a activar
   * @return el efecto del paquete medido en esa calibración; vacío si no se
   *     midió. Un paquete sin efecto o que aleja se informa sin impedir
   *     activar */
  public java.util.Optional<ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect.Result> effect(UUID next) {
    return metrics == null ? java.util.Optional.empty() : metrics.findEffect(next);
  }

  /** @param course id del curso/cohorte
   * @param next id de la calibración candidata a activar
   * @return desafíos afectados si se activara {@code next} en lugar */
  public CalibrationMigrationPreview preview(UUID course, UUID next) {
    return r.preview(course, next);
  }
}
