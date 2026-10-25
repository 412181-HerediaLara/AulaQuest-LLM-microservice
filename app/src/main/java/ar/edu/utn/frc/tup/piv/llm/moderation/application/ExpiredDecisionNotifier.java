package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionExpiredEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;

/** Avisa a chat que un candidato PENDING no se pudo resolver. Solo avisa si la
 * decisión vigente sigue PENDING: con una decisión final el mensaje ya tiene su
 * veredicto y un EXPIRED lo mandaría a revisión sin motivo. */
public class ExpiredDecisionNotifier {

  /** Decisiones append-only. */
  private final ModerationDecisionRepositoryPort decisions;
  /** Publicador de eventos de moderación. */
  private final ModerationEventPublisherPort publisher;

  /** @param decisionsParam decisiones append-only
   * @param publisherParam publicador de eventos de moderación */
  public ExpiredDecisionNotifier(
      ModerationDecisionRepositoryPort decisionsParam, ModerationEventPublisherPort publisherParam) {
    this.decisions = decisionsParam;
    this.publisher = publisherParam;
  }

  /** Publica EXPIRED si el mensaje sigue PENDING. Va dentro de la transacción
   * que marca FAILED el trabajo, así el aviso no se pierde. No pensado para
   * extensión.
   * @param messageId clave de idempotencia del mensaje */
  public void notifyExpired(String messageId) {
    notifyExpired(messageId, null);
  }

  /** @param messageId message
   * @param diagnosticCode safe terminal diagnosis */
  public void notifyExpired(String messageId, String diagnosticCode) {
    // Una consulta por vencido: aceptable hoy; si una caída larga deja lotes
    // enormes, conviene leer las decisiones por lotes.
    decisions
        .findLatestByKey(messageId)
        .filter(decision -> decision.getDecision() == ModerationDecisionEnum.PENDING)
        .ifPresent(
            pending ->
                publisher.publishDecisionExpired(
                    new ModerationDecisionExpiredEvent(
                        messageId, pending.getIncidentId(), null, diagnosticCode)));
  }
}
