package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore.EmbeddedChunk;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore.PendingChunk;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reindexado de fragmentos RAG (LLM-EP09-H03, #3948): completa los que
 * quedaron pendientes de embedding (#3947) y reembebe los de otro modelo
 * (ADR-023, plan de reindexado). Cada lote se toma, vectoriza y guarda en una
 * sola transacción: si el proceso se cae, el lote vuelve a quedar pendiente. */
@Service
public class RagReindexService {
  /** Registro del avance (sin contenido de los fragmentos). */
  private static final Logger LOG = LoggerFactory.getLogger(RagReindexService.class);

  /** Cola de reindexado. */
  private final RagReindexStore store;
  /** Vectorización por el AI Gateway (timeout, reintentos, breaker, uso). */
  private final EmbeddingInvocationService embeddings;
  /** Fragmentos por lote. */
  private final int batchSize;
  /** Timeout de cada llamada de embeddings. */
  private final Duration timeout;

  /** @param storeParam cola de reindexado
   * @param embeddingsParam vectorización por el AI Gateway
   * @param batchSizeParam fragmentos por lote
   * @param timeoutMs timeout de cada llamada de embeddings, en milisegundos */
  public RagReindexService(
      RagReindexStore storeParam,
      EmbeddingInvocationService embeddingsParam,
      @Value("${llm.rag.reindex.batch-size:32}") int batchSizeParam,
      @Value("${llm.rag.embedding-timeout-ms:8000}") long timeoutMs) {
    this.store = storeParam;
    this.embeddings = embeddingsParam;
    this.batchSize = batchSizeParam;
    this.timeout = Duration.ofMillis(timeoutMs);
  }

  /** Toma un lote, lo reembebe y guarda vector y modelo. Un fragmento sin
   * vector en la respuesta sigue pendiente; si falla la llamada, la
   * transacción se revierte y el lote queda para el próximo ciclo.
   * @return fragmentos actualizados en este lote */
  @Transactional
  public int reindexNextBatch() {
    List<PendingChunk> batch = store.claimBatch(batchSize);
    if (batch.isEmpty()) {
      return 0;
    }
    // ADR-027: cada curso puede tener su modelo de embeddings; se vectoriza por curso.
    Map<UUID, List<PendingChunk>> byCourse = new LinkedHashMap<>();
    batch.forEach(chunk -> byCourse.computeIfAbsent(chunk.courseCohortId(), k -> new ArrayList<>()).add(chunk));
    List<EmbeddedChunk> embedded = new ArrayList<>(batch.size());
    byCourse.forEach((course, chunks) -> embedded.addAll(embed(course, chunks)));
    store.update(embedded);
    LOG.info("Reindexado RAG [lote={}, actualizados={}]", batch.size(), embedded.size());
    return embedded.size();
  }

  private List<EmbeddedChunk> embed(UUID course, List<PendingChunk> chunks) {
    List<EmbeddingResult> results =
        AiCallScope.with(
            new AiCallAttribution(AiCallDomain.RAG, course, null),
            () -> embeddings.embedBatch(chunks.stream().map(PendingChunk::content).toList(), timeout));
    List<EmbeddedChunk> embedded = new ArrayList<>(chunks.size());
    for (int i = 0; i < chunks.size() && i < results.size(); i++) {
      EmbeddingResult result = results.get(i);
      if (result != null && result.vector() != null && result.vector().length > 0) {
        embedded.add(new EmbeddedChunk(chunks.get(i).id(), result.vector(), result.modelKey()));
      }
    }
    return embedded;
  }

  /** @param documentIds documentos a consultar
   * @return fragmentos pendientes de reindexar por documento */
  public Map<UUID, Integer> pendingByDocument(Collection<UUID> documentIds) {
    return store.pendingByDocument(documentIds);
  }
}
