package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Página de fragmentos indexados de un documento RAG.
 * @param content fragmentos de la página
 * @param page índice de página (base 0)
 * @param size tamaño de página solicitado
 * @param totalElements cantidad total de fragmentos
 * @param totalPages cantidad total de páginas */
public record DocumentChunkPage(
    List<DocumentChunk> content,
    int page,
    int size,
    long totalElements,
    int totalPages) {

  /** Crea una página calculando automáticamente el total de páginas.
   * @param content lista de fragmentos del documento
   * @param page índice de página (base 0)
   * @param size tamaño de página
   * @param totalElements cantidad total de fragmentos
   * @return instancia de {@link DocumentChunkPage} */
  public static DocumentChunkPage of(
      List<DocumentChunk> content, int page, int size, long totalElements) {
    int totalPages = size > 0 ? (int) Math.ceil((double) totalElements / size) : 0;
    return new DocumentChunkPage(
        content != null ? List.copyOf(content) : List.of(), page, size, totalElements, totalPages);
  }
}
