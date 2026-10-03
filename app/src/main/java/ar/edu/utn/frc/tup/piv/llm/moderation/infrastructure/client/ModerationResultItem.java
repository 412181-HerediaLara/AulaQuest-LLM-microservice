package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;

/** Un resultado de {@code /v1/moderations} de OpenAI.
 * @param flagged si OpenAI marcó el texto
 * @param categories categoría marcada o no
 * @param categoryScores score por categoría */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ModerationResultItem(
    @JsonProperty("flagged") Boolean flagged,
    @JsonProperty("categories") Map<String, Boolean> categories,
    @JsonProperty("category_scores") Map<String, Double> categoryScores) { }
