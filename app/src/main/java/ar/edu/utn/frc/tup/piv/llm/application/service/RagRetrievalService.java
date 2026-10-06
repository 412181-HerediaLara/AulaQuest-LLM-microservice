package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Búsqueda vectorial del chat RAG con instrumentación de métricas (#4010).
 * Encapsula la exclusión de fragmentos sospechosos y el registro de latencia y
 * volumen de retrieval, separándolo de la orquestación de {@link
 * RagChatService}. */
public class RagRetrievalService {

  /** Almacén vectorial de búsqueda por similitud. */
  private final VectorStorePort vectorStore;
  /** Política de respaldo vigente (exclusión de sospechosos, #3955). */
  private final SupportPolicyPort supportPolicies;
  /** Métricas de retrieval y similitud. */
  private final RagMetrics metrics;

  /** @param vectorStoreParam almacén vectorial de búsqueda por similitud
   * @param supportPoliciesParam política de respaldo vigente
   * @param metricsParam métricas de retrieval */
  public RagRetrievalService(
      VectorStorePort vectorStoreParam,
      SupportPolicyPort supportPoliciesParam,
      RagMetrics metricsParam) {
    this.vectorStore = vectorStoreParam;
    this.supportPolicies = supportPoliciesParam;
    this.metrics = metricsParam;
  }

  /** @param courseCohortId cohorte propietaria (clave de partición)
   * @param authorizedDocIds fuentes autorizadas de la cohorte
   * @param vector embedding de la pregunta
   * @param topK fragmentos mejor puntuados a recuperar
   * @return los fragmentos recuperados, en orden de similitud */
  public List<DocumentChunk> retrieve(
      UUID courseCohortId, List<UUID> authorizedDocIds, float[] vector, int topK) {
    long start = System.nanoTime();
    List<DocumentChunk> retrieved;
    try {
      retrieved =
          supportPolicies.excludeSuspectChunks()
              ? vectorStore.searchTopKExcludingSuspects(
                  courseCohortId, authorizedDocIds, vector, topK)
              : vectorStore.searchTopK(courseCohortId, authorizedDocIds, vector, topK);
      metrics.recordRetrievalDuration(
          Duration.ofNanos(System.nanoTime() - start), retrieved.isEmpty() ? "empty" : "success");
    } catch (RuntimeException exception) {
      metrics.recordRetrievalDuration(Duration.ofNanos(System.nanoTime() - start), "error");
      throw exception;
    }
    metrics.recordChunksRetrieved(retrieved.size());
    for (DocumentChunk chunk : retrieved) {
      metrics.recordSimilarityScore(chunk.similarityScore());
    }
    return retrieved;
  }
}
