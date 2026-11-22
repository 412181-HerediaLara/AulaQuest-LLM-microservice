package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

// Versión de skill; el aviso de recalibración solo aparece en true.
// @param skillVersionId versión @param artifactId familia
// @param skillKey clave de compatibilidad @param name nombre
// @param description descripción @param version número @param state estado
// @param contentHash huella @param contentMarkdown contenido, o null
// @param recalibrationRequired true si hay que recalibrar para usarla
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
}
