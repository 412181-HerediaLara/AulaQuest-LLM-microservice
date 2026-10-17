package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Puerto de indexado del material (LLM-EP09-H10, T2): la escritura de los
 * artefactos de recuperación (vectores y/o léxico) detrás de un único punto,
 * con selector de motor por configuración. Con la Opción B del ADR-025 el
 * tsvector es una columna generada: la fila ya materializa ambos artefactos y
 * esta fachada decide si se generan embeddings ({@link #vectorsEnabled()}),
 * delegando en {@link VectorStorePort} y {@link LexicalIndexPort}. */
public interface MaterialIndexPort {

  /** @return {@code true} si la modalidad configurada genera embeddings; la
   *     ingesta consulta este valor para no invocar al proveedor en modo léxico */
  boolean vectorsEnabled();

  /** Reemplaza los fragmentos de un documento por los nuevos.
   * @param documentId documento cuyos fragmentos se reemplazan
   * @param chunks fragmentos nuevos a indexar
   * @param embeddings embeddings por fragmento (por posición), o {@code null} */
  void indexChunks(UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings);

  /** Como {@link #indexChunks(UUID, List, List)}, marcando los fragmentos con
   * patrones de instrucción (#3960).
   * @param documentId documento cuyos fragmentos se reemplazan
   * @param chunks fragmentos nuevos a indexar
   * @param embeddings embeddings por fragmento (por posición), o {@code null}
   * @param instructionSuspectIds ids de los fragmentos marcados */
  default void indexChunks(
      UUID documentId,
      List<DocumentChunk> chunks,
      List<EmbeddingResult> embeddings,
      Set<UUID> instructionSuspectIds) {
    indexChunks(documentId, chunks, embeddings);
  }

  /** Agrega un fragmento individual (ej. un diagrama decodificado) sin tocar los
   * demás.
   * @param chunk fragmento a agregar
   * @param embedding embedding del fragmento, o {@code null} */
  void addChunk(DocumentChunk chunk, EmbeddingResult embedding);

  /** @param documentId documento cuyos fragmentos se eliminan */
  void deleteChunks(UUID documentId);

  /** @param documentId documento cuyos fragmentos se listan
   * @return todos los fragmentos indexados de ese documento */
  List<DocumentChunk> getChunks(UUID documentId);

  /** Facade solo-vectores para contextos sin selector de modalidad (pruebas y
   * wiring acotado): delega todas las escrituras en {@code store} y reporta
   * {@link #vectorsEnabled()} como {@code true}.
   * @param store almacén vectorial al que se delega
   * @return un puerto de indexado que escribe directamente en {@code store} */
  static MaterialIndexPort vectorsOnly(VectorStorePort store) {
    return new MaterialIndexPort() {
      @Override
      public boolean vectorsEnabled() {
        return true;
      }

      @Override
      public void indexChunks(
          UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings) {
        store.indexChunks(documentId, chunks, embeddings);
      }

      @Override
      public void indexChunks(
          UUID documentId,
          List<DocumentChunk> chunks,
          List<EmbeddingResult> embeddings,
          Set<UUID> instructionSuspectIds) {
        store.indexChunks(documentId, chunks, embeddings, instructionSuspectIds);
      }

      @Override
      public void addChunk(DocumentChunk chunk, EmbeddingResult embedding) {
        store.addChunk(chunk, embedding);
      }

      @Override
      public void deleteChunks(UUID documentId) {
        store.deleteChunks(documentId);
      }

      @Override
      public List<DocumentChunk> getChunks(UUID documentId) {
        return store.getChunks(documentId);
      }
    };
  }
}
