package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.StabilityGroup;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** DTO de frontera HTTP para {@link StabilityGroup}: expone el grupo de
 * estabilidad en snake_case sin filtrar el tipo de
 * {@code adapter.out.persistence}.
 * @param id id del grupo de estabilidad
 * @param state estado del grupo
 * @param maeSpread dispersión de MAE entre las corridas del grupo
 * @param createdAt fecha de creación
 * @param finishedAt fecha de finalización, o {@code null} si sigue en curso
 * @param runs corridas del grupo */
public record StabilityGroupResponse(
    UUID id,
    String state,
    @JsonProperty("mae_spread") BigDecimal maeSpread,
    @JsonProperty("created_at") Instant createdAt,
    @JsonProperty("finished_at") Instant finishedAt,
    List<CalibrationRunResponse> runs) {

  /** @param group grupo de estabilidad del adaptador de persistencia
   * @return el DTO de frontera equivalente */
  public static StabilityGroupResponse from(StabilityGroup group) {
    return new StabilityGroupResponse(
        group.id(),
        group.state(),
        group.maeSpread(),
        group.createdAt(),
        group.finishedAt(),
        CalibrationRunResponse.from(group.runs()));
  }

  /** @param groups grupos de estabilidad del adaptador de persistencia
   * @return los DTO de frontera equivalentes */
  public static List<StabilityGroupResponse> from(List<StabilityGroup> groups) {
    return groups.stream().map(StabilityGroupResponse::from).toList();
  }
}
