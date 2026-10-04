package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.Profile;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/** DTO de frontera HTTP para {@link Profile}: expone el perfil de calibración
 * institucional en snake_case sin filtrar el tipo de
 * {@code adapter.out.persistence}.
 * @param goldenSetVersionId versión de golden set institucional configurada
 * @param rubricVersionId versión de rúbrica institucional configurada
 * @param configuredAt fecha de configuración */
public record InstitutionalProfileResponse(
    @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
    @JsonProperty("rubric_version_id") UUID rubricVersionId,
    @JsonProperty("configured_at") Instant configuredAt) {

  /** @param profile perfil del adaptador de persistencia
   * @return el DTO de frontera equivalente */
  public static InstitutionalProfileResponse from(Profile profile) {
    return new InstitutionalProfileResponse(
        profile.goldenSetVersionId(), profile.rubricVersionId(), profile.configuredAt());
  }
}
