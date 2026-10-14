package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.skill;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Vista de una skill marcada como favorita por un usuario (D-06, D-135).
 * @param userId usuario que marcó el favorito.
 * @param skillKey clave de la skill.
 * @param version versión a la que quedó fijado el favorito.
 * @param name nombre visible.
 * @param description descripción.
 * @param currentSkillVersion versión actual disponible en el catálogo.
 * @param isVersionMatching si la versión fijada coincide con la actual.
 * @param isAvailable si la skill sigue disponible para el usuario. */
@SuppressWarnings("PMD.CommentSize")
public record SkillFavoriteResponse(
    @JsonProperty("user_id") UUID userId,
    @JsonProperty("skill_key") String skillKey,
    int version,
    String name,
    String description,
    @JsonProperty("current_skill_version") int currentSkillVersion,
    @JsonProperty("is_version_matching") boolean isVersionMatching,
    @JsonProperty("is_available") boolean isAvailable) { }
