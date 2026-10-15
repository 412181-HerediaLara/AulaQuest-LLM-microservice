package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Explicit replacement request; workers never create replacements.
 * @param failedRunId affected calibration run
 * @param oldSkillVersionId unsafe version
 * @param replacementSkillVersionId explicitly selected replacement
 */
public record SkillReplacementRequest(
    @NotNull @JsonProperty("failed_run_id") UUID failedRunId,
    @NotNull @JsonProperty("old_skill_version_id") UUID oldSkillVersionId,
    @NotNull @JsonProperty("replacement_skill_version_id") UUID replacementSkillVersionId) {
}
