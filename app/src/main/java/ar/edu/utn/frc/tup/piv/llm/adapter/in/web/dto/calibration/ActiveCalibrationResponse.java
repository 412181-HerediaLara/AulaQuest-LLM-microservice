package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

// Calibración activa de un curso expuesta en el contrato HTTP, en snake_case.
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
