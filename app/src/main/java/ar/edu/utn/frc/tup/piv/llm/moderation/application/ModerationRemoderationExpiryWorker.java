package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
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

/** Vence los trabajos de la cola que esperan más que el TTL (24 h por defecto,
 * {@code llm.moderation.queue.ttl}): pasan a FAILED y se borra el texto del
 * alumno (E-7). Cuenta en la misma métrica que el worker de re-moderación
 * ({@code llm.moderation.queue.failed}), así la alerta de FAILED también ve los
 * vencidos. Cada vencido se avisa a chat con MODERATION_DECISION_EXPIRED en la
 * misma transacción. */
@Component
public class ModerationRemoderationExpiryWorker {

  /** Logger de la clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ModerationRemoderationExpiryWorker.class);

  /** Cola de re-moderación. */
  private final ModerationRemoderationQueuePort queue;
  /** Transacción: marcar FAILED y avisar a chat es una sola cosa. */
  private final TransactionOperations transactions;
  /** Avisa a chat de cada candidato vencido. */
  private final ExpiredDecisionNotifier expiredNotifier;
  /** Antigüedad máxima de un trabajo pendiente. */
  private final Duration ttl;
  /** Trabajos que terminaron en FAILED (misma métrica que el worker de la cola). */
  private final Counter failedCounter;

  /** @param storage cola, decisiones y transacción
   * @param publisher publicador de eventos de moderación
   * @param ttlParam antigüedad máxima de un trabajo pendiente
   * @param meterRegistry registro de métricas */
  public ModerationRemoderationExpiryWorker(
      ModerationRemoderationWorker.Storage storage,
      ModerationEventPublisherPort publisher,
      @Value("${llm.moderation.queue.ttl:PT24H}") Duration ttlParam,
      MeterRegistry meterRegistry) {
    this.queue = storage.queue();
    this.transactions = storage.transactions();
    this.expiredNotifier = new ExpiredDecisionNotifier(storage.decisions(), publisher);
    this.ttl = ttlParam;
    this.failedCounter =
        Counter.builder("llm.moderation.queue.failed")
            .description("Re-moderation jobs that ran out of retries")
            .register(meterRegistry);
  }

  /** Vence los trabajos viejos de la cola, uno por transacción: si falla el
   * aviso de uno, ese vuelve a PENDING y se reintenta en la próxima pasada, y
   * los demás siguen. La primera pasada espera una hora, como las siguientes:
   * al arrancar no hay nada que haya envejecido. */
  @Scheduled(
      initialDelayString = "${llm.moderation.queue.expiry-delay-ms:3600000}",
      fixedDelayString = "${llm.moderation.queue.expiry-delay-ms:3600000}")
  public void expire() {
    int expired = 0;
    for (String messageId : queue.findExpired(ttl)) {
      if (expireOne(messageId)) {
        expired++;
      }
    }
    if (expired > 0) {
      failedCounter.increment(expired);
      LOG.warn("{} trabajos de re-moderación vencieron (TTL {}): FAILED, sin texto.", expired, ttl);
    }
  }

  /** FAILED y EXPIRED de un mensaje en una sola transacción. Solo el tipo de
   * la excepción: su mensaje puede traer datos del alumno (E-7).
   * @param messageId mensaje del trabajo a vencer
   * @return {@code true} si quedó vencido y avisado */
  private boolean expireOne(String messageId) {
    try {
      return Boolean.TRUE.equals(
          transactions.execute(
              status -> {
                boolean expired = queue.expire(messageId, ttl);
                if (expired) {
                  expiredNotifier.notifyExpired(messageId, "TTL_EXPIRED");
                }
                return expired;
              }));
    } catch (RuntimeException e) {
      LOG.error(
          "No se pudo vencer message_id='{}': {}. Se reintenta en la próxima pasada.",
          LogSafe.value(messageId), e.getClass().getSimpleName());
      return false;
    }
  }
}
