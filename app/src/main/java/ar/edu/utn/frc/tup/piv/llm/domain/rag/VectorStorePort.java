package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Persistencia y búsqueda por similitud de {@link DocumentChunk}. Aislado
 * detrás de un puerto porque el motor concreto (pgvector hoy) es un detalle de
 * infraestructura reemplazable, no una regla de negocio — mismo principio que
 * {@link ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort}.
 * No conoce `RagDocument`: la metadata del documento vive en
 * `infrastructure/persistence/RagDocumentRepository` (persistencia simple. */
public interface VectorStorePort {
  /** Reemplaza (si existieran) los chunks de `documentId` por los nuevos, con
   * su embedding.
   * @param documentId documento cuyos chunks se reemplazan
   * @param chunks fragmentos nuevos a indexar
   * @param embeddings embeddings correspondientes a cada fragmento */
  void indexChunks(UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings);

  /** Como {@link #indexChunks(UUID, List, List)}, marcando los fragmentos con
   * patrones de instrucción (#3960); por defecto ignora las marcas.
   * @param documentId documento cuyos chunks se reemplazan
   * @param chunks fragmentos nuevos a indexar
   * @param embeddings embeddings correspondientes a cada fragmento
   * @param instructionSuspectIds ids de los fragmentos marcados */
  default void indexChunks(
      UUID documentId,
      List<DocumentChunk> chunks,
      List<EmbeddingResult> embeddings,
      Set<UUID> instructionSuspectIds) {
    indexChunks(documentId, chunks, embeddings);
  }

  /** Agrega un chunk individual (ej. un diagrama decodificado) sin tocar los
   * demás.
   * @param chunk fragmento a agregar
   * @param embedding embedding correspondiente al fragmento */
  void addChunk(DocumentChunk chunk, EmbeddingResult embedding);

  /** Búsqueda semántica cruzada multi-documento. El aislamiento por cohorte.
   * @param courseCohortId curso/cohorte al que pertenecen los documentos
   * @param documentIds documentos sobre los que se restringe la búsqueda
   * @param queryVector vector de la consulta
   * @param topK cantidad máxima de fragmentos a devolver
   * @return los fragmentos más similares al vector de consulta */
  List<DocumentChunk> searchTopK(
      UUID courseCohortId, List<UUID> documentIds, float[] queryVector, int topK);

  /** Como {@link #searchTopK}, sin los fragmentos marcados (#3960) si se pueden.
   * @param courseCohortId curso/cohorte al que pertenecen los documentos
   * @param documentIds documentos sobre los que se restringe la búsqueda
   * @param queryVector vector de la consulta
   * @param topK cantidad máxima de fragmentos a devolver
   * @return los fragmentos más similares al vector de consulta */
  default List<DocumentChunk> searchTopKExcludingSuspects(
      UUID courseCohortId, List<UUID> documentIds, float[] queryVector, int topK) {
    return searchTopK(courseCohortId, documentIds, queryVector, topK);
  }

  /** Búsqueda acotada por unidad (HU 11990). El default <b>no filtra</b>: ignora
   * {@code maxUnitOrder}; un adaptador que deba respetarlo lo sobrescribe
   * (como {@code PgVectorStoreAdapter}). {@inheritDoc} */
  default List<DocumentChunk> searchTopKUpToUnit(
      UUID courseCohortId,
      List<UUID> documentIds,
      float[] queryVector,
      int topK,
      boolean excludeInstructionSuspect,
      int maxUnitOrder) {
    if (excludeInstructionSuspect) {
      return searchTopKExcludingSuspects(courseCohortId, documentIds, queryVector, topK);
    }
    return searchTopK(courseCohortId, documentIds, queryVector, topK);
  }

  /** @param documentId documento cuyos fragmentos se listan
   * @return todos los fragmentos indexados de ese documento */
  List<DocumentChunk> getChunks(UUID documentId);

  /** @param documentId documento cuyos fragmentos se eliminan */
  void deleteChunks(UUID documentId);
}
