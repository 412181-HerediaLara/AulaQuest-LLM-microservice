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
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("skills_outdated") Boolean skillsOutdated,
    @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("base_guide_outdated") Boolean baseGuideOutdated) {

  /** @param active calibración activa de dominio
   * @return el DTO de frontera equivalente, sin la marca de skills */
  public static ActiveCalibrationResponse from(ActiveCalibration active) {
    return from(active, false);
  }

  /** @param active calibración activa de dominio
   * @param skillsOutdated si las skills del curso ya no son las de la calibración
   * @return el DTO de frontera; la marca solo aparece cuando es verdadera */
  public static ActiveCalibrationResponse from(ActiveCalibration active, boolean skillsOutdated) {
    return from(active, skillsOutdated, false);
  }

  /**
   * @param active calibración activa de dominio
   * @param outdated si algo de lo que evalúa ya no es lo de la calibración
   *     (skills, reglas o guía base)
   * @param baseGuideOutdated si el motivo es que la organización publicó otra
   *     guía base
   * @return el DTO de frontera; las marcas solo aparecen cuando son verdaderas
   */
  public static ActiveCalibrationResponse from(ActiveCalibration active, boolean outdated,
      boolean baseGuideOutdated) {
    return new ActiveCalibrationResponse(
        active.courseId(), active.calibrationRunId(), active.activatedAt(),
        outdated || baseGuideOutdated ? Boolean.TRUE : null, baseGuideOutdated ? Boolean.TRUE : null);
  }
}
