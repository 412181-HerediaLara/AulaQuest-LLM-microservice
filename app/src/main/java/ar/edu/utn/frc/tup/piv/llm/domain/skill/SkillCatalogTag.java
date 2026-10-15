package ar.edu.utn.frc.tup.piv.llm.domain.skill;

import java.util.UUID;
import java.util.Locale;

/** Safe catalog tag owned by this service.
 * @param id tag identifier
 * @param name normalized name
 * @param displayName display label
 * @param type governance type */
public record SkillCatalogTag(UUID id, String name, String displayName, TagType type) {
  /** Normalizes and validates a tag. */
  public SkillCatalogTag {
    if (name == null || name.isBlank() || type == null) {
      throw new IllegalArgumentException("Tag identity is required");
    }
    name = name.trim().toLowerCase(Locale.ROOT);
  }

  /** Governance class of a tag. */
  public enum TagType {
    /** Centrally governed tag. */
    CENTRAL,
    /** Skill-author tag. */
    CUSTOM
  }
}
