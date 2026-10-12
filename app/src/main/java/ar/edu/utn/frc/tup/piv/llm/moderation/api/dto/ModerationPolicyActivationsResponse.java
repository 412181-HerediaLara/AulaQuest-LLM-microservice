package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Registro de activaciones, de la más nueva a la más vieja.
 * @param items las activaciones */
public record ModerationPolicyActivationsResponse(
    @JsonProperty("items") List<ModerationPolicyActivationResponse> items) {
}
