package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

/** Cita de documento y página de los fragmentos RAG (LLM-S18-H01 · T1).
 * @param documentId documento fuente (4.13.0); falta en réplicas viejas
 * @param documentName nombre del documento fuente.
 * @param pageNumber número de página dentro del documento.
 * @param chunkIndex fragmento dentro del documento (4.13.0).
 * @param excerpt fragmento de texto citado. */
public record MentionCitationDto(
    @JsonProperty("document_id") UUID documentId,
    @JsonProperty("document_name") String documentName,
    @JsonProperty("page_number") int pageNumber,
    @JsonProperty("chunk_index") Integer chunkIndex,
    String excerpt) {

  /** @param documentNameParam nombre del documento fuente.
   * @param page número de página.
   * @param excerptParam fragmento de texto citado. */
  public MentionCitationDto(String documentNameParam, int page, String excerptParam) {
    this(null, documentNameParam, page, null, excerptParam);
  }
}
