package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillCatalogPort.CatalogEntry;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** HTTP projection of a visible versioned skill catalog entry.
 * @param skillVersionId identificador de versión de skill
 * @param artifactId identificador de artefacto
 * @param skillKey clave funcional de la skill
 * @param name nombre de la skill
 * @param description descripción funcional
 * @param visibility visibilidad (PUBLIC o PRIVATE)
 * @param state estado de ciclo de vida
 * @param authorId usuario autor
 * @param executionOrder orden de ejecución
 * @param tags etiquetas del catálogo */
@SuppressWarnings("PMD.CommentSize")
public record SkillCatalogEntryResponse(
    @JsonProperty("skill_version_id") UUID skillVersionId,
    @JsonProperty("artifact_id") UUID artifactId,
    @JsonProperty("skill_key") String skillKey,
    String name,
    String description,
    String visibility,
    String state,
    @JsonProperty("author_id") UUID authorId,
    @JsonProperty("execution_order") int executionOrder,
    List<String> tags) {

  /** Maps the application projection to its wire representation.
   * @param entry catalog application value
   * @return HTTP response projection */
  public static SkillCatalogEntryResponse from(CatalogEntry entry) {
    return new SkillCatalogEntryResponse(
        entry.skillVersionId(),
        entry.artifactId(),
        entry.skillKey(),
        entry.name(),
        entry.description(),
        entry.visibility(),
        entry.state(),
        entry.authorId(),
        entry.executionOrder(),
        entry.tags());
  }
}
