package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

/** Request to create an independent private clone.
 * @param targetSkillKey destination key */
public record CloneSkillRequest(@NotBlank @JsonProperty("target_skill_key") String targetSkillKey) { }
