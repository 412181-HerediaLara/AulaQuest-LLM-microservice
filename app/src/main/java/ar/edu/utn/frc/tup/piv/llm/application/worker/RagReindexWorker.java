package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagReindexService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Reindexa fragmentos RAG en segundo plano (#3948), un lote por ciclo. Varias
 * instancias pueden correrlo a la vez: la cola es {@code SKIP LOCKED}. */
@Component
@ConditionalOnProperty(prefix = "llm.rag.reindex", name = "enabled", havingValue = "true")
public class RagReindexWorker {
  /** Fallas del ciclo (el Gateway ya reintentó y abre el breaker si sigue). */
  private static final Logger LOG = LoggerFactory.getLogger(RagReindexWorker.class);

  /** Reindexado por lotes. */
  private final RagReindexService reindex;

  /** @param reindexParam reindexado por lotes */
  public RagReindexWorker(RagReindexService reindexParam) {
    this.reindex = reindexParam;
  }

  /** Procesa un lote; si falla, el lote queda pendiente para el próximo ciclo. */
  @Scheduled(fixedDelayString = "${llm.rag.reindex.poll-delay-ms:30000}")
  public void dispatch() {
    try {
      reindex.reindexNextBatch();
    } catch (RuntimeException failure) {
      LOG.warn("Reindexado RAG pospuesto [motivo={}]", failure.getClass().getSimpleName());
    }
  }
}
