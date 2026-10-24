package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.util.List;
import java.util.stream.Collectors;

/** Construye las citas de fuentes del chat RAG (HU #3989): ubicación del
 * fragmento, extracto recortado y, si vino de una figura, su clasificación
 * visual. Aislado de {@link RagChatService} para mantener la orquestación
 * acotada. */
public final class RagCitationFactory {

  /** Nombre mostrado cuando el fragmento no trae nombre de documento. */
  private static final String FALLBACK_DOCUMENT_NAME = "Documento";

  private RagCitationFactory() { }

  /** @param citationChunks fragmentos citados, ya recortados al top-k
   * @param snippetLength longitud máxima del extracto por cita
   * @return las citas de fuente listas para el contrato HTTP */
  public static List<RagChatService.SourceCitation> build(
      List<DocumentChunk> citationChunks, int snippetLength) {
    return citationChunks.stream()
        .map(
            chunk ->
                new RagChatService.SourceCitation(
                    chunk.documentId(),
                    chunk.documentName() != null ? chunk.documentName() : FALLBACK_DOCUMENT_NAME,
                    chunk.pageNumber(),
                    chunk.chunkIndex(),
                    chunk.similarityScore(),
                    truncate(chunk.contentText(), snippetLength),
                    chunk.pageType(),
                    chunk.imageRef(),
                    chunk.sourcePath(),
                    chunk.sourceRevision()))
        .collect(Collectors.toList());
  }

  private static String truncate(String text, int maxLength) {
    if (text == null) {
      return "";
    }
    return text.length() <= maxLength ? text : text.substring(0, maxLength) + "...";
  }
}
