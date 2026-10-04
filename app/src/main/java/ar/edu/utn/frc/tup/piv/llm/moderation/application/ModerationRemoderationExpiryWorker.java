package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/** Vence los trabajos que superan el TTL ({@code llm.moderation.queue.ttl}):
 * FAILED, sin texto del alumno (E-7) y cierre con BLOCK por defecto
 * ({@link ModerationFailClosedResolver}). Suma a la métrica
 * {@code llm.moderation.queue.failed}, igual que el worker de la cola. */
@Component
public class ModerationRemoderationExpiryWorker {

  /** Logger de la clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ModerationRemoderationExpiryWorker.class);

  /** Cola de re-moderación. */
  private final ModerationRemoderationQueuePort queue;
  /** Antigüedad máxima de un trabajo pendiente. */
  private final Duration ttl;
  /** Trabajos que terminaron en FAILED (misma métrica que el worker de la cola). */
  private final Counter failedCounter;
  /** Cierra cada mensaje vencido con BLOCK por defecto. */
  private final ModerationFailClosedResolver failClosed;
  /** Vencimiento y veredicto final en una sola transacción. */
  private final TransactionOperations transactions;

  /** @param queueParam cola de re-moderación
   * @param ttlParam antigüedad máxima de un trabajo pendiente
   * @param meterRegistry registro de métricas
   * @param failClosedParam cierre BLOCK por defecto de cada vencido
   * @param transactionsParam agrupa el vencimiento y los veredictos */
  public ModerationRemoderationExpiryWorker(
      ModerationRemoderationQueuePort queueParam,
      @Value("${llm.moderation.queue.ttl:PT24H}") Duration ttlParam,
      MeterRegistry meterRegistry,
      ModerationFailClosedResolver failClosedParam,
      TransactionOperations transactionsParam) {
    this.queue = queueParam;
    this.ttl = ttlParam;
    this.failClosed = failClosedParam;
    this.transactions = transactionsParam;
    this.failedCounter =
        Counter.builder("llm.moderation.queue.failed")
            .description("Re-moderation jobs that ran out of retries")
            .register(meterRegistry);
  }

  /** Vence los trabajos viejos de la cola. La primera pasada espera una
   * hora, como las siguientes: al arrancar no hay nada que haya envejecido. */
  @Scheduled(
      initialDelayString = "${llm.moderation.queue.expiry-delay-ms:3600000}",
      fixedDelayString = "${llm.moderation.queue.expiry-delay-ms:3600000}")
  public void expire() {
    int expired =
        transactions.execute(
            status -> {
              List<RemoderationWorkItem> items = queue.expireOlderThan(ttl);
              items.forEach(failClosed::resolve);
              return items.size();
            });
    if (expired > 0) {
      failedCounter.increment(expired);
      LOG.warn(
          "{} trabajos de re-moderación vencieron (TTL {}): FAILED, sin texto, BLOCK por defecto.",
          expired, ttl);
    }
  }
}
