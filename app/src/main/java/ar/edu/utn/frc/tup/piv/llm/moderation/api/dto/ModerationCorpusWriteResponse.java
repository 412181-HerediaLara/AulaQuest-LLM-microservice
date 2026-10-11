package ar.edu.utn.frc.tup.piv.llm.moderation.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Resultado de un alta, edición o baja.
 * @param corpusCase el caso resultante (el borrado, en una baja)
 * @param corpusVersion versión del corpus tras el cambio */
public record ModerationCorpusWriteResponse(
    @JsonProperty("case") ModerationCorpusCaseResponse corpusCase,
    @JsonProperty("corpus_version") int corpusVersion) {
}
