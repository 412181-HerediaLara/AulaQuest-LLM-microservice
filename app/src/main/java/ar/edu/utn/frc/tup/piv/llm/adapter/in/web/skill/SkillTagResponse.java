package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillCatalogTag;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Public projection of a catalog tag.
 * @param id tag identifier
 * @param name normalized name
 * @param displayName display label
 * @param type governance type */
public record SkillTagResponse(
    UUID id,
    String name,
    @JsonProperty("display_name") String displayName,
    String type) {
  /** Converts a domain tag to the HTTP projection.
   * @param tag domain tag
   * @return HTTP response */
  public static SkillTagResponse from(SkillCatalogTag tag) {
    return new SkillTagResponse(tag.id(), tag.name(), tag.displayName(), tag.type().name());
  }
}
