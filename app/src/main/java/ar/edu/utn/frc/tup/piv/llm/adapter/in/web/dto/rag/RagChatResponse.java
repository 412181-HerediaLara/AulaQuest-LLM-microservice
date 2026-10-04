package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/** Frontera HTTP en snake_case de la respuesta de {@code POST /rag/chat}.
 * Espejo de {@code RagChatResponse} del contrato v1: aplana los grupos
 * {@code Answer}/{@code Usage}/{@code Sources} de {@link RagChatService.Response}
 * sin exponer el tipo de aplicación. */
public record RagChatResponse(
    String respuesta,
    String estado,
    @JsonProperty("mensaje_validacion") String mensajeValidacion,
    @JsonProperty("tokens_gastados") int tokensGastados,
    boolean cached,
    @JsonProperty("rol_tutor") String rolTutor,
    List<Citation> fuentes,
    @JsonProperty("conversacion_id") UUID conversacionId) {

  /** @param response respuesta interna del servicio RAG.
   * @return el DTO de frontera equivalente. */
  public static RagChatResponse from(RagChatService.Response response) {
    return new RagChatResponse(
        response.respuesta(),
        response.estado(),
        response.mensajeValidacion(),
        response.tokensGastados(),
        response.cached(),
        response.rolTutor(),
        response.fuentes() == null
            ? null
            : response.fuentes().stream().map(Citation::from).toList(),
        response.conversacionId());
  }

  /** Cita de una fuente recuperada; espejo de {@code RagSourceCitation}. */
  public record Citation(
      @JsonProperty("document_id") UUID documentId,
      @JsonProperty("document_name") String documentName,
      @JsonProperty("page_number") int pageNumber,
      @JsonProperty("chunk_index") int chunkIndex,
      double score,
      @JsonProperty("texto_extracto") String textoExtracto) {

    static Citation from(RagChatService.SourceCitation citation) {
      return new Citation(
          citation.documentId(),
          citation.documentName(),
          citation.pageNumber(),
          citation.chunkIndex(),
          citation.score(),
          citation.textoExtracto());
    }
  }
}
