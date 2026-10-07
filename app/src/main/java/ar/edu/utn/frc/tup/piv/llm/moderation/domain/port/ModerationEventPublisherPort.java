package ar.edu.utn.frc.tup.piv.llm.moderation.domain.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionExpiredEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationResolutionDomainEvent;

/** Puerto de dominio para la emisión de eventos de moderación (LLM-S12-H02 / T4
 * y EP-08 H01-05). */
public interface ModerationEventPublisherPort {

  /** @param event evento de desbloqueo de mensaje a publicar */
  void publishMessageUnblocked(ModerationResolutionDomainEvent event);

  /** Emite el veredicto diferido (EP-08, H01-05): avisa a chat que un
   * {@code PENDING} se resolvió. En modo mock (S1) no falla si notificaciones no
   * está conectado.
   * @param event veredicto final que reemplaza al {@code PENDING} */
  void publishDecisionResolved(ModerationDecisionResolvedEvent event);

  /** Emite el vencimiento: nadie pudo resolver el {@code PENDING}. Chat lo
   * manda a revisión manual del docente.
   * @param event candidato que agotó los reintentos o superó el TTL */
  void publishDecisionExpired(ModerationDecisionExpiredEvent event);
}
