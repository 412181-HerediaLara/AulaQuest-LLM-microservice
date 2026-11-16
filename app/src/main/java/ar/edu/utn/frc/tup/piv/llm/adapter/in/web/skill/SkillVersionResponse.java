package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Versión de skill. {@code recalibration_required} solo aparece en true: avisa
 * que la calibración vigente del curso debe recalibrarse para usar esta versión. */
public record SkillVersionResponse(
    @JsonProperty("skill_version_id") UUID skillVersionId,
    @JsonProperty("artifact_id") UUID artifactId,
    @JsonProperty("skill_key") String skillKey,
    String name,
    String description,
    int version,
    String state,
    @JsonProperty("content_hash") String contentHash,
    @JsonProperty("content_markdown") String contentMarkdown,
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("recalibration_required") Boolean recalibrationRequired) {

  /** Versión sin aviso de recalibración (contrato anterior).
   * @param skillVersionId versión
   * @param artifactId familia
   * @param skillKey clave de compatibilidad
   * @param name nombre
   * @param description descripción
   * @param version número de versión
   * @param state estado
   * @param contentHash huella del contenido
   * @param contentMarkdown contenido, o null si no se expone */
  public SkillVersionResponse(UUID skillVersionId, UUID artifactId, String skillKey, String name,
      String description, int version, String state, String contentHash, String contentMarkdown) {
    this(skillVersionId, artifactId, skillKey, name, description, version, state, contentHash,
        contentMarkdown, null);
  }
}
