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

  /** Indexa los fragmentos de un documento con la configuración de su idioma
   * (registro 2026-11-17). Por defecto no hace nada: sin motor que lo soporte,
   * todo queda en español.
   * @param documentId documento cuyos fragmentos se reindexan
   * @param language idioma del índice léxico */
  default void setLanguage(UUID documentId, LexicalLanguage language) {
    // Sin motor que distinga idiomas no hay nada que hacer.
  }

  /** Pone en el idioma del documento los fragmentos que se le suman después de
   * indexarlo (por ejemplo, la descripción de un diagrama), que nacen en español.
   * Por defecto no hace nada.
   * @param documentId documento cuyos fragmentos se alinean */
  default void alignLanguage(UUID documentId) {
    // Sin motor que distinga idiomas no hay nada que hacer.
  }
}
