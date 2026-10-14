package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/* Vista de una skill marcada como favorita por un usuario (D-06, D-135). */
public record SkillFavoriteResponse(
    @JsonProperty("user_id") UUID userId,
    @JsonProperty("skill_key") String skillKey,
    int version,
    String name,
    String description,
    @JsonProperty("current_skill_version") int currentSkillVersion,
    @JsonProperty("is_version_matching") boolean isVersionMatching,
    @JsonProperty("is_available") boolean isAvailable) { }
