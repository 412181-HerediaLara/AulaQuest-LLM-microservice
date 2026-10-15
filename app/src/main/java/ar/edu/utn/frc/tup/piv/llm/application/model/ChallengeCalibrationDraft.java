package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Additive changes proposed for a challenge calibration overlay.
 * @param skills skill version changes requested for the challenge
 * @param dimensions rubric dimension weight overrides
 * @param goldenSetVersionId replacement Golden Set, when supplied */
public record ChallengeCalibrationDraft(
    List<SkillOverlayEntry> skills, List<DimensionOverride> dimensions, UUID goldenSetVersionId) {
  /** Skill version change requested for a challenge.
   * @param skillVersionId version to add, keep, remove, or replace
   * @param action operation applied to the skill version
   * @param replacesSkillVersionId existing version replaced by this version */
  public record SkillOverlayEntry(UUID skillVersionId, String action, UUID replacesSkillVersionId) { }

  /** Rubric dimension weight override.
   * @param key rubric dimension key
   * @param weight proposed weight for the dimension */
  public record DimensionOverride(String key, BigDecimal weight) { }
}
