package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.LexicalSearchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRetrievalPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RetrievalQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.StructuralNoiseFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Recuperación del chat RAG con instrumentación de métricas (#4010),
 * implementando el puerto unificado {@link MaterialRetrievalPort}
 * (LLM-EP09-H10, tarea T8). Despacha a la búsqueda densa cuando la consulta trae
 * vector, o a la léxica cuando no lo trae; encapsula la exclusión de fragmentos
 * sospechosos y el registro de latencia y volumen, separándolo de la
 * orquestación de {@link RagChatService}. */
public class RagRetrievalService implements MaterialRetrievalPort {

  /** Almacén vectorial de búsqueda por similitud. */
  private final VectorStorePort vectorStore;
  /** Búsqueda léxica determinística (modo SIN IA). */
  private final LexicalSearchPort lexicalSearch;
  /** Política de respaldo vigente (exclusión de sospechosos, #3955). */
  private final SupportPolicyPort supportPolicies;
  /** Métricas de retrieval y similitud. */
  private final RagMetrics metrics;

  /** @param vectorStoreParam almacén vectorial de búsqueda por similitud
   * @param lexicalSearchParam búsqueda léxica del modo SIN IA
   * @param supportPoliciesParam política de respaldo vigente
   * @param metricsParam métricas de retrieval */
  public RagRetrievalService(
      VectorStorePort vectorStoreParam,
      LexicalSearchPort lexicalSearchParam,
      SupportPolicyPort supportPoliciesParam,
      RagMetrics metricsParam) {
    this.vectorStore = vectorStoreParam;
    this.lexicalSearch = lexicalSearchParam;
    this.supportPolicies = supportPoliciesParam;
    this.metrics = metricsParam;
  }

  /** Constructor de compatibilidad sin camino léxico: todo retrieval es denso.
   * @param vectorStoreParam almacén vectorial de búsqueda por similitud
   * @param supportPoliciesParam política de respaldo vigente
   * @param metricsParam métricas de retrieval */
  public RagRetrievalService(
      VectorStorePort vectorStoreParam,
      SupportPolicyPort supportPoliciesParam,
      RagMetrics metricsParam) {
    this(vectorStoreParam, (courseCohortId, documentIds, query, topK) -> List.of(),
        supportPoliciesParam, metricsParam);
  }

  /** @param courseCohortId cohorte propietaria (clave de partición)
   * @param authorizedDocIds fuentes autorizadas de la cohorte
   * @param query pregunta, vector opcional (nulo ⇒ léxico) y top-K
   * @return los fragmentos recuperados y la modalidad usada */
  @Override
  public RetrievalResult retrieve(
      UUID courseCohortId, List<UUID> authorizedDocIds, RetrievalQuery query) {
    if (query.vector() == null) {
      return new RetrievalResult(searchLexical(courseCohortId, authorizedDocIds, query), RagModality.SIN_IA);
    }
    List<DocumentChunk> dense = searchVector(courseCohortId, authorizedDocIds, query);
    if (dense.isEmpty() && query.text() != null) {
      // La búsqueda vectorial solo ve los fragmentos del modelo vigente: sin
      // ninguno (reindexado en curso tras cambiar de modelo, p. ej. al activar
      // o quitar la key de embeddings del docente) responde la léxica.
      List<DocumentChunk> lexical = searchLexical(courseCohortId, authorizedDocIds, query);
      if (!lexical.isEmpty()) {
        return new RetrievalResult(lexical, RagModality.SIN_IA);
      }
    }
    return new RetrievalResult(dense, RagModality.CON_IA);
  }

  /** Compatibilidad con la firma vectorial previa (#4010).
   * @param courseCohortId cohorte propietaria
   * @param authorizedDocIds fuentes autorizadas de la cohorte
   * @param vector embedding de la pregunta
   * @param topK fragmentos mejor puntuados a recuperar
   * @return los fragmentos recuperados, en orden de similitud */
  public List<DocumentChunk> retrieve(
      UUID courseCohortId, List<UUID> authorizedDocIds, float[] vector, int topK) {
    return retrieve(courseCohortId, authorizedDocIds, new RetrievalQuery(null, vector, topK))
        .chunks();
  }

  private List<DocumentChunk> searchVector(
      UUID courseCohortId, List<UUID> authorizedDocIds, RetrievalQuery query) {
    long start = System.nanoTime();
    List<DocumentChunk> retrieved;
    try {
      retrieved =
          supportPolicies.excludeSuspectChunks()
              ? vectorStore.searchTopKExcludingSuspects(
                  courseCohortId, authorizedDocIds, query.vector(), query.topK())
              : vectorStore.searchTopK(
                  courseCohortId, authorizedDocIds, query.vector(), query.topK());
      recordRetrieval(start, retrieved);
    } catch (RuntimeException exception) {
      metrics.recordRetrievalDuration(Duration.ofNanos(System.nanoTime() - start), "error");
      throw exception;
    }
    return filterClean(retrieved);
  }

  private List<DocumentChunk> searchLexical(
      UUID courseCohortId, List<UUID> authorizedDocIds, RetrievalQuery query) {
    long start = System.nanoTime();
    List<DocumentChunk> retrieved;
    try {
      retrieved =
          lexicalSearch.searchTopK(courseCohortId, authorizedDocIds, query.text(), query.topK());
      recordRetrieval(start, retrieved);
    } catch (RuntimeException exception) {
      metrics.recordRetrievalDuration(Duration.ofNanos(System.nanoTime() - start), "error");
      throw exception;
    }
    return filterClean(retrieved);
  }

  private static List<DocumentChunk> filterClean(List<DocumentChunk> chunks) {
    if (chunks == null || chunks.isEmpty()) {
      return List.of();
    }
    return chunks.stream()
        .filter(chunk -> !StructuralNoiseFilter.isStructuralNoise(chunk))
        .toList();
  }

  private void recordRetrieval(long start, List<DocumentChunk> retrieved) {
    metrics.recordRetrievalDuration(
        Duration.ofNanos(System.nanoTime() - start), retrieved.isEmpty() ? "empty" : "success");
    metrics.recordChunksRetrieved(retrieved.size());
    for (DocumentChunk chunk : retrieved) {
      metrics.recordSimilarityScore(chunk.similarityScore());
    }
  }
}
