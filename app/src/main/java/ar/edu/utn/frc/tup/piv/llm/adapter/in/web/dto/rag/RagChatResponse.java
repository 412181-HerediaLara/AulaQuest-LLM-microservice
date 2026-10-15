package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagChatService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Respuesta HTTP snake_case de POST /rag/chat (respuesta y fuentes).
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RagChatResponse(
    String respuesta,
    String estado,
    @JsonProperty("mensaje_validacion") String mensajeValidacion,
    @JsonProperty("tokens_gastados") int tokensGastados,
    boolean cached,
    @JsonProperty("rol_tutor") String rolTutor,
    List<Citation> fuentes,
    @JsonProperty("conversacion_id") UUID conversacionId,
    Notice notice) {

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
        response.conversacionId(),
        noticeFor(response));
  }

  /** Aviso estructurado para que el front traduzca sin leer el texto.
   * @param code identificador estable del aviso
   * @param params datos variables del aviso */
  public record Notice(String code, Map<String, Object> params) { }

  private static Notice noticeFor(RagChatService.Response response) {
    String estado = response.estado();
    if (estado == null) {
      return null;
    }
    return switch (estado) {
      case "BLOCKED_INJECTION", "BLOCKED_NO_SOURCE" ->
          new Notice("LLM_TUTOR_BLOCKED", Map.of());
      case "ABSTAINED_INSUFFICIENT_SUPPORT", "ABSTAINED_INVALID_CITATION" ->
          new Notice("LLM_TUTOR_INSUFFICIENT_MATERIAL", Map.of());
      case "UNAVAILABLE" -> new Notice("LLM_TUTOR_UNAVAILABLE", Map.of());
      case "OK", "" -> response.cached()
          ? new Notice("LLM_TUTOR_CACHED", Map.of()) : null;
      default -> response.cached()
          ? new Notice("LLM_TUTOR_CACHED", Map.of()) : null;
    };
  }

  // Cita de una fuente recuperada; espejo de RagSourceCitation.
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
