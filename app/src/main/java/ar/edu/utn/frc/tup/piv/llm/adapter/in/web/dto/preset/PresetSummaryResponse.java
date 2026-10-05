package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetSummary;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

// DTO de frontera HTTP para PresetSummary; componentes en snake_case.
public record PresetSummaryResponse(
    UUID id,
    String title,
    @JsonProperty("author_name") String authorName,
    String visibility,
    @JsonProperty("dimension_count") int dimensionCount,
    @JsonProperty("golden_set_case_count") int goldenSetCaseCount,
    @JsonProperty("created_at") Instant createdAt) {

  /**
   * @param summary tarjeta de una plantilla comunitaria.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static PresetSummaryResponse from(PresetSummary summary) {
    return new PresetSummaryResponse(
        summary.id(),
        summary.title(),
        summary.authorName(),
        summary.visibility() == null ? null : summary.visibility().name(),
        summary.dimensionCount(),
        summary.goldenSetCaseCount(),
        summary.createdAt());
  }
}
