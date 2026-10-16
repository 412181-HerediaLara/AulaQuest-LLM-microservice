package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

public record ChallengeCalibrationDraftRequest(
    List<SkillOverlayEntry> skills,
    List<DimensionOverride> dimensions,
    @JsonProperty("golden_set_version_id") UUID goldenSetVersionId) {
  public record SkillOverlayEntry(
      @JsonProperty("skill_version_id") UUID skillVersionId,
      String action,
      @JsonProperty("replaces_skill_version_id") UUID replacesSkillVersionId) { }
  public record DimensionOverride(String key, java.math.BigDecimal weight) { }
}
