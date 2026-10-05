package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Cita de documento y página extraída de fragmentos RAG (HU LLM-S18-H01 · T1).
 *
 * @param documentName nombre del documento fuente.
 * @param pageNumber número de página dentro del documento.
 * @param excerpt fragmento de texto citado.
 */
public record MentionCitationDto(
    @JsonProperty("document_name") String documentName,
    @JsonProperty("page_number") int pageNumber,
    String excerpt) { }
