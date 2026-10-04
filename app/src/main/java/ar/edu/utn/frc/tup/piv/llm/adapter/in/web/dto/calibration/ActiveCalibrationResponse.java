package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** DTO de frontera HTTP para {@link ActiveCalibration}: expone la calibración
 * activa de un curso en snake_case sin filtrar el tipo de {@code domain}.
 * @param courseId curso propietario de la calibración
 * @param calibrationRunId corrida de calibración activa
 * @param activatedAt fecha de activación */
public record ActiveCalibrationResponse(
    @JsonProperty("course_id") UUID courseId,
    @JsonProperty("calibration_run_id") UUID calibrationRunId,
    @JsonProperty("activated_at") OffsetDateTime activatedAt) {

  /** @param active calibración activa de dominio
   * @return el DTO de frontera equivalente */
  public static ActiveCalibrationResponse from(ActiveCalibration active) {
    return new ActiveCalibrationResponse(
        active.courseId(), active.calibrationRunId(), active.activatedAt());
  }
}
