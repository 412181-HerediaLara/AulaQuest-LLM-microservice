package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Resultado del alta de un caso al golden.
 * @param corpusCase el caso guardado
 * @param goldenVersion versión nueva del golden
 * @param corpusVersion versión del corpus tras el cambio */
public record ModerationGoldenWriteResponse(
    @JsonProperty("case") ModerationCorpusCaseResponse corpusCase,
    @JsonProperty("golden_version") int goldenVersion,
    @JsonProperty("corpus_version") int corpusVersion) {
}
