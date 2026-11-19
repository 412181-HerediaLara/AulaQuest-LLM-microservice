package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/** Replacement of the active course-level skill set; an empty list clears it.
 * @param skillVersionIds exact versions that stay active, in execution order
 */
public record SkillAttachmentReplaceRequest(
    @NotNull @JsonProperty("skill_version_ids") List<UUID> skillVersionIds) {
}
