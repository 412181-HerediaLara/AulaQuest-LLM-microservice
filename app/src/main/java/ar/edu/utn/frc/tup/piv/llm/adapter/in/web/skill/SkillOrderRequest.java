package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import java.util.UUID;

/** Complete ordered catalog selection for a course.
 * @param skillVersionIds ordered versions */
public record SkillOrderRequest(
    @NotEmpty @JsonProperty("skill_version_ids") List<UUID> skillVersionIds) { }
