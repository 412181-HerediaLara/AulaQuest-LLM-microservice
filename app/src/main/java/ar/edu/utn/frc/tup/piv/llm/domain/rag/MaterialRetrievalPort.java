package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;
import java.util.UUID;

/** Puerto de recuperación unificado del chat RAG (LLM-EP09-H10, tarea T8):
 * desacopla la orquestación de la modalidad y del motor concreto. Despacha a la
 * búsqueda densa ({@link VectorStorePort}) cuando la consulta trae vector, o a
 * la búsqueda léxica ({@link LexicalSearchPort}) cuando no lo trae. */
public interface MaterialRetrievalPort {

  /** Recupera los fragmentos más relevantes para la consulta.
   * @param courseCohortId cohorte propietaria (clave de partición)
   * @param documentIds documentos autorizados sobre los que restringir
   * @param query pregunta, vector opcional y top-K
   * @return los fragmentos recuperados y la modalidad efectivamente usada */
  RetrievalResult retrieve(UUID courseCohortId, List<UUID> documentIds, RetrievalQuery query);

  /** Fragmentos recuperados y modalidad usada.
   * @param chunks fragmentos en orden de relevancia
   * @param modality modalidad que produjo la recuperación */
  record RetrievalResult(List<DocumentChunk> chunks, RagModality modality) { }
}
