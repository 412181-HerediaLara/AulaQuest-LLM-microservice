package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Búsqueda vectorial sobre los fragmentos de las fuentes propias del cuaderno. */
public interface NotebookChunkSearchPort {

  /** @param courseCohortId cohorte propietaria
   * @param learnerId alumno dueño
   * @param queryVector vector de la consulta
   * @param topK cantidad máxima de fragmentos a recuperar
   * @param allowedSources fuentes propias permitidas; si es vacía, no busca en ninguna
   * @param embeddingModel modelo activo de embeddings, o {@code null} si no filtra
   * @return fragmentos ordenados por similitud descendente */
  List<DocumentChunk> search(UUID courseCohortId, UUID learnerId, float[] queryVector,
      int topK, Set<UUID> allowedSources, String embeddingModel);
}
