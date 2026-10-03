package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Respuesta de {@code /v1/moderations} de OpenAI.
 * @param id id de la respuesta
 * @param model modelo que respondió
 * @param results un resultado por input */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ModerationApiResponse(
    @JsonProperty("id") String id,
    @JsonProperty("model") String model,
    @JsonProperty("results") List<ModerationResultItem> results) { }
