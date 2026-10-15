package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import jakarta.validation.constraints.Size;

/**
 * @param name display name
 * @param description metadata description
 * @param visibility PUBLIC or PRIVATE
 */
public record UpdateSkillMetadataRequest(
    @Size(max = MAX_NAME_LENGTH) String name,
    @Size(max = MAX_DESCRIPTION_LENGTH) String description,
    String visibility) {
  /** Maximum display-name length. */
  public static final int MAX_NAME_LENGTH = 120;
  /** Maximum description length. */
  public static final int MAX_DESCRIPTION_LENGTH = 500;
}
