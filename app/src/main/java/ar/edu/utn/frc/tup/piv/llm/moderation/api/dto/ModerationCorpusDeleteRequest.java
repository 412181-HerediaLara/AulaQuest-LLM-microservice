package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Baja de un caso (DELETE /admin/moderation/corpus/cases/{caseId}).
 * @param reason motivo de la baja */
public record ModerationCorpusDeleteRequest(
    @NotBlank(message = "reason is required")
        @Size(max = ModerationCorpusCaseRequest.MAX_REASON,
            message = "reason must be at most 500 characters")
        @JsonProperty("reason")
        String reason) {
}
