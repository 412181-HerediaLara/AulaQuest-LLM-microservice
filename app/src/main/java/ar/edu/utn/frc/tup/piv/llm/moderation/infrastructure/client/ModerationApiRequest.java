package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Cuerpo del POST a {@code /v1/moderations} de OpenAI. Lo comparten el
 * adapter contextual y el clasificador omni del Round Robin.
 * @param input texto a moderar
 * @param model modelo de moderación */
public record ModerationApiRequest(
    @JsonProperty("input") String input, @JsonProperty("model") String model) { }
