package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.UUID;

// DTO de frontera HTTP para PresetDetail; componentes en snake_case.
public record PresetDetailResponse(
    UUID id,
    String title,
    String description,
    @JsonProperty("author_user_id") UUID authorUserId,
    @JsonProperty("author_name") String authorName,
    PresetVisibility visibility,
    @JsonProperty("course_id") UUID courseId,
    @JsonProperty("rubric_snapshot") JsonNode rubricSnapshot,
    @JsonProperty("suggested_user_prompt") String suggestedUserPrompt,
    @JsonProperty("golden_set_snapshot") JsonNode goldenSetSnapshot,
    @JsonProperty("created_at") Instant createdAt) {

  /**
   * @param detail plantilla comunitaria completa.
   * @return el DTO de frontera con los nombres de cable en snake_case.
   */
  public static PresetDetailResponse from(PresetDetail detail) {
    return new PresetDetailResponse(
        detail.id(),
        detail.title(),
        detail.description(),
        detail.authorUserId(),
        detail.authorName(),
        detail.visibility(),
        detail.courseId(),
        PresetSnapshotWireKeys.toWire(detail.rubricSnapshot()),
        detail.suggestedUserPrompt(),
        PresetSnapshotWireKeys.toWire(detail.goldenSetSnapshot()),
        detail.createdAt());
  }
}
