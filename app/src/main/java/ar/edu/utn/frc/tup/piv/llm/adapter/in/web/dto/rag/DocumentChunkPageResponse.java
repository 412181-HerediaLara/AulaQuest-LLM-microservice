package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunkPage;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Envoltorio paginado de fragmentos de un documento RAG.
 * @param content lista de fragmentos de la página
 * @param page índice de página (base 0)
 * @param size tamaño de página
 * @param totalElements total de fragmentos disponibles
 * @param totalPages total de páginas calculadas */
public record DocumentChunkPageResponse(
    List<DocumentChunkResponse> content,
    int page,
    int size,
    @JsonProperty("total_elements") long totalElements,
    @JsonProperty("total_pages") int totalPages) {

  /** @param domainPage página de dominio a convertir
   * @return DTO de respuesta paginado */
  public static DocumentChunkPageResponse from(DocumentChunkPage domainPage) {
    List<DocumentChunkResponse> items = domainPage.content() != null
        ? domainPage.content().stream().map(DocumentChunkResponse::from).toList()
        : List.of();
    return new DocumentChunkPageResponse(
        items,
        domainPage.page(),
        domainPage.size(),
        domainPage.totalElements(),
        domainPage.totalPages());
  }
}
