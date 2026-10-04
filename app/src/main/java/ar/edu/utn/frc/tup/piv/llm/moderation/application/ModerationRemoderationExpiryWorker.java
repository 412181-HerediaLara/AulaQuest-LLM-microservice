package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

/** Vence los trabajos que superan el TTL ({@code llm.moderation.queue.ttl}):
 * BLOCK por defecto ({@link ModerationFailClosedResolver}) y FAILED sin el texto
 * del alumno (E-7). Va en lotes y una transacción por trabajo: uno que falla no
 * frena a los demás. Suma a {@code llm.moderation.queue.failed} solo lo que cerró. */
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
  /** Veredicto final y cierre del trabajo en una sola transacción. */
  private final TransactionOperations transactions;
  /** Trabajos vencidos por consulta. */
  private final int batchSize;

  /** @param queueParam cola de re-moderación
   * @param ttlParam antigüedad máxima de un trabajo pendiente
   * @param meterRegistry registro de métricas
   * @param failClosedParam cierre BLOCK por defecto de cada vencido
   * @param transactionsParam agrupa el veredicto y el cierre de cada trabajo
   * @param batchSizeParam trabajos vencidos por consulta */
  public ModerationRemoderationExpiryWorker(
      ModerationRemoderationQueuePort queueParam,
      @Value("${llm.moderation.queue.ttl:PT24H}") Duration ttlParam,
      MeterRegistry meterRegistry,
      ModerationFailClosedResolver failClosedParam,
      TransactionOperations transactionsParam,
      @Value("${llm.moderation.queue.expiry-batch-size:100}") int batchSizeParam) {
    this.queue = queueParam;
    this.ttl = ttlParam;
    this.failClosed = failClosedParam;
    this.transactions = transactionsParam;
    this.batchSize = Math.max(1, batchSizeParam);
    this.failedCounter =
        Counter.builder("llm.moderation.queue.failed")
            .description("Re-moderation jobs that ran out of retries or expired")
            .register(meterRegistry);
  }

  /** Vence los trabajos viejos de la cola, en lotes hasta que no quede ninguno
   * que se pueda cerrar. La primera pasada espera una hora, como las siguientes:
   * al arrancar no hay nada que haya envejecido. */
  @Scheduled(
      initialDelayString = "${llm.moderation.queue.expiry-delay-ms:3600000}",
      fixedDelayString = "${llm.moderation.queue.expiry-delay-ms:3600000}")
  public void expire() {
    int blocked = 0;
    int handled;
    do {
      handled = 0;
      for (RemoderationWorkItem item : queue.findExpired(ttl, batchSize)) {
        Outcome outcome = closeOne(item);
        if (outcome != Outcome.ERROR) {
          handled++;
        }
        if (outcome == Outcome.BLOCKED) {
          blocked++;
        }
      }
    } while (handled > 0);
    if (blocked > 0) {
      failedCounter.increment(blocked);
      LOG.warn(
          "{} trabajos de re-moderación vencieron (TTL {}): BLOCK por defecto, sin texto.",
          blocked, ttl);
    }
  }

  /** BLOCK por defecto y cierre del trabajo en una transacción; si falla, el
   * trabajo sigue PENDING y se reintenta en la próxima pasada.
   * @param item trabajo vencido
   * @return qué pasó con el trabajo */
  private Outcome closeOne(RemoderationWorkItem item) {
    try {
      return transactions.execute(
          status -> {
            if (failClosed.resolve(item)) {
              queue.markFailed(item.id());
              return Outcome.BLOCKED;
            }
            queue.markDone(item.id());
            return Outcome.ALREADY_RESOLVED;
          });
    } catch (RuntimeException e) {
      LOG.error(
          "No se pudo cerrar el trabajo vencido de message_id='{}': {}",
          LogSafe.value(item.messageId()), e.getClass().getSimpleName());
      return Outcome.ERROR;
    }
  }

  /** Resultado de cerrar un trabajo vencido. */
  private enum Outcome {
    /** Se insertó el BLOCK por defecto y el trabajo quedó FAILED. */
    BLOCKED,
    /** El mensaje ya tenía veredicto: el trabajo quedó DONE. */
    ALREADY_RESOLVED,
    /** Falló; el trabajo sigue PENDING. */
    ERROR
  }
}
