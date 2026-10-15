package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import jakarta.validation.constraints.NotBlank;

/** Requested lifecycle state change.
 * @param target target state
 * @param reason safe transition reason
 */
public record SkillTransitionRequest(@NotBlank String target, @NotBlank String reason) {
}
