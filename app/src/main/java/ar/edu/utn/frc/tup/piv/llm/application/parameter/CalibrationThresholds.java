package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Umbrales con los que una corrida de calibración aprueba. Son los de
 * llm-service (`llm.calibration.verdict`), iguales para todas las
 * organizaciones y cursos: no se consultan a Backoffice. */
@Component
public class CalibrationThresholds {

  /** Umbrales configurados, fijos mientras corre la aplicación. */
  private final Thresholds configured;

  /** @param properties umbrales configurados del veredicto */
  public CalibrationThresholds(CalibrationVerdictProperties properties) {
    configured = properties.thresholds();
  }

  /** @param courseId curso cuya corrida se juzga; no cambia el resultado
   * @return los umbrales configurados */
  public Thresholds current(UUID courseId) {
    return configured;
  }

  /** @param courseId curso cuya corrida se juzga; no cambia el resultado
   * @return los umbrales configurados */
  public Thresholds forRun(UUID courseId) {
    return configured;
  }

  /** Para la corrida institucional, que no tiene curso.
   * @return los umbrales configurados */
  public Thresholds forInstitutionalRun() {
    return configured;
  }
}
