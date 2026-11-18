package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

// Calibración activa de un curso expuesta en el contrato HTTP, en snake_case.
public record ActiveCalibrationResponse(
    @JsonProperty("course_id") UUID courseId,
    @JsonProperty("calibration_run_id") UUID calibrationRunId,
    @JsonProperty("activated_at") OffsetDateTime activatedAt,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("skills_outdated") Boolean skillsOutdated) {

  /** @param active calibración activa de dominio
   * @return el DTO de frontera equivalente, sin la marca de skills */
  public static ActiveCalibrationResponse from(ActiveCalibration active) {
    return from(active, false);
  }

  /** @param active calibración activa de dominio
   * @param skillsOutdated si las skills del curso ya no son las de la calibración
   * @return el DTO de frontera; la marca solo aparece cuando es verdadera */
  public static ActiveCalibrationResponse from(ActiveCalibration active, boolean skillsOutdated) {
    return new ActiveCalibrationResponse(
        active.courseId(), active.calibrationRunId(), active.activatedAt(),
        skillsOutdated ? Boolean.TRUE : null);
  }
}
