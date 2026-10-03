package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Vence los trabajos de la cola que esperan más que el TTL (24 h por defecto):
 * pasan a FAILED y se borra el texto del alumno (E-7). */
@Component
public class ModerationRemoderationExpiryWorker {

  /** Logger de la clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ModerationRemoderationExpiryWorker.class);

  /** Cola de re-moderación. */
  private final ModerationRemoderationQueuePort queue;
  /** Antigüedad máxima de un trabajo pendiente. */
  private final Duration ttl;

  /** @param queueParam cola de re-moderación
   * @param ttlParam antigüedad máxima de un trabajo pendiente */
  public ModerationRemoderationExpiryWorker(
      ModerationRemoderationQueuePort queueParam,
      @Value("${llm.moderation.queue-ttl:PT24H}") Duration ttlParam) {
    this.queue = queueParam;
    this.ttl = ttlParam;
  }

  /** Vence los trabajos viejos de la cola. */
  @Scheduled(fixedDelayString = "${llm.moderation.queue-expiry-delay-ms:3600000}")
  public void expire() {
    int expired = queue.expireOlderThan(ttl);
    if (expired > 0) {
      LOG.warn("{} trabajos de re-moderación vencieron (TTL {}): FAILED, sin texto.", expired, ttl);
    }
  }
}
