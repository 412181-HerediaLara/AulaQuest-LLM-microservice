package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Versiones de política, de la más nueva a la más vieja.
 * @param activeVersion la que rige; nula si rige el application.yml
 * @param items las versiones */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ModerationPolicyVersionsResponse(
    @JsonProperty("active_version") Integer activeVersion,
    @JsonProperty("items") List<ModerationPolicyVersionResponse> items) {
}
