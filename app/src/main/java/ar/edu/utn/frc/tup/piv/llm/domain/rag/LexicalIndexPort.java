package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;
import java.util.UUID;

/** Puerto de escritura del índice léxico (LLM-EP09-H10, T2): el motor concreto
 * (FTS nativo hoy; BM25 o Lucene como fallback diferido) es un detalle
 * reemplazable, igual que {@link VectorStorePort}. Con la Opción B del ADR-025
 * el tsvector es una columna generada de {@code rag_chunks}, así que el
 * adaptador FTS no escribe nada extra; el puerto deja lugar a un motor externo
 * (Lucene) sin cambiar a los consumidores. */
public interface LexicalIndexPort {

  /** Asegura que los fragmentos dados queden consultables por el motor léxico.
   * @param documentId documento cuyos fragmentos se indexan
   * @param chunks fragmentos a indexar */
  void indexChunks(UUID documentId, List<DocumentChunk> chunks);

  /** Elimina del índice léxico los fragmentos de un documento.
   * @param documentId documento cuyos fragmentos se eliminan */
  void deleteChunks(UUID documentId);

  /** @param documentId documento cuyos fragmentos se listan
   * @return los fragmentos indexados de ese documento */
  List<DocumentChunk> getChunks(UUID documentId);
}
