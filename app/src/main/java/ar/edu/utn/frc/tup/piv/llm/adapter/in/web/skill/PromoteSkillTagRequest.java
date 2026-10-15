package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/** Request to promote a custom tag into the service-owned central catalog.
 * @param name normalized name
 * @param displayName display label */
public record PromoteSkillTagRequest(
    @NotBlank String name,
    @NotBlank @JsonProperty("display_name") String displayName) { }
