package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Página de casos del corpus.
 * @param items casos de la página
 * @param page número de página, desde 0
 * @param size casos por página
 * @param total casos que cumplen el filtro
 * @param corpusVersion versión vigente del corpus */
public record ModerationCorpusPageResponse(
    @JsonProperty("items") List<ModerationCorpusCaseResponse> items,
    @JsonProperty("page") int page,
    @JsonProperty("size") int size,
    @JsonProperty("total") long total,
    @JsonProperty("corpus_version") int corpusVersion) {
}
