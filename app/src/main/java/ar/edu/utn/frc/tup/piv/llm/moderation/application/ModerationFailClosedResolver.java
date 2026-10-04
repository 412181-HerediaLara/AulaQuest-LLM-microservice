package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Cierra un mensaje que la re-moderación no pudo clasificar (reintentos o TTL
 * agotados): inserta un BLOCK por defecto que reemplaza al PENDING y emite
 * MODERATION_DECISION_RESOLVED, para que chat no deje el mensaje retenido para
 * siempre. Fail-closed: sin veredicto de un proveedor no se publica. Quien lo
 * llama lo ejecuta dentro de su transacción junto con el cierre del trabajo. */
@Component
public class ModerationFailClosedResolver {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationFailClosedResolver.class);

  /** Decisiones append-only. */
  private final ModerationDecisionRepositoryPort decisions;
  /** Publicador del veredicto diferido. */
  private final ModerationEventPublisherPort eventPublisher;

  /** @param decisionsParam decisiones append-only
   * @param eventPublisherParam publicador del veredicto diferido */
  public ModerationFailClosedResolver(
      ModerationDecisionRepositoryPort decisionsParam,
      ModerationEventPublisherPort eventPublisherParam) {
    this.decisions = decisionsParam;
    this.eventPublisher = eventPublisherParam;
  }

  /** Idempotente: si la clave ya tiene decisión final no hace nada, y si otro
   * worker ganó la carrera no repite el evento. No pensado para extensión.
   * @param item trabajo que no se pudo re-moderar
   * @return {@code true} si insertó el BLOCK y emitió el evento */
  public boolean resolve(RemoderationWorkItem item) {
    Optional<ModerationDecision> latest = decisions.findLatestByKey(item.messageId());
    if (latest.filter(d -> d.getDecision() != ModerationDecisionEnum.PENDING).isPresent()) {
      return false;
    }
    // El hash del PENDING: el texto del trabajo ya puede estar borrado (TTL, E-7).
    String contentHash = latest.map(ModerationDecision::getContentHash).orElse("");
    ModerationDecision block = ModerationDecision.failClosed(item.messageId(), contentHash);
    ModerationDecision saved =
        decisions.insertSuperseding(item.messageId(), block, item.courseId(), null, null);
    if (!block.getIncidentId().equals(saved.getIncidentId())) {
      return false;
    }
    eventPublisher.publishDecisionResolved(
        new ModerationDecisionResolvedEvent(
            item.messageId(),
            saved.getDecision().name(),
            saved.getSeverity(),
            saved.getIncidentId(),
            null));
    LOG.warn(
        "Re-moderación sin veredicto: message_id='{}' queda BLOCK por defecto (fail-closed).",
        LogSafe.value(item.messageId()));
    return true;
  }
}
