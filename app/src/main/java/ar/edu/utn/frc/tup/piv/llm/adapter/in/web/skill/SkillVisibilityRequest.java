package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import jakarta.validation.constraints.NotBlank;

/** Metadata visibility update.
 * @param name display name
 * @param description functional description
 * @param visibility target visibility */
public record SkillVisibilityRequest(@NotBlank String name, String description,
    @NotBlank String visibility) { }
