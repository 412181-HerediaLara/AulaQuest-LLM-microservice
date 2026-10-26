package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

public record SkillVersionResponse(
    @JsonProperty("skill_version_id") UUID skillVersionId,
    @JsonProperty("artifact_id") UUID artifactId,
    @JsonProperty("skill_key") String skillKey,
    String name,
    String description,
    int version,
    String state,
    @JsonProperty("content_hash") String contentHash,
    @JsonProperty("content_markdown") String contentMarkdown) {
}
