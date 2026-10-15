package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.UUID;

/** Ordered exact-version attachment request.
 * @param challengeId optional challenge scope
 * @param skillVersionIds exact versions in execution order
 */
public record SkillAttachmentRequest(
    @JsonProperty("challenge_id") UUID challengeId,
    @NotEmpty @JsonProperty("skill_version_ids") List<UUID> skillVersionIds) {
}
