package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;

/** Durable replay and committed transition bookkeeping. */
final class ModerationDecisionPersistence {
  /** Existing deterministic classifier identity. */
  private static final String DETERMINISTIC = "deterministic";

  /** Explicit internal quota policy. */
  private static final String QUOTA_EXHAUSTED = "QUOTA_EXHAUSTED";

  private ModerationDecisionPersistence() { }

  /** @param repository durable decisions
   * @param metrics committed transition metrics
   * @param decision decisión a guardar
   * @param command comando con curso y rol
   * @param replaceLegacy true si reemplaza un ALLOW v1.1 sin severidad
   * @return la decisión vigente de la clave */
  static ModerationDecision persist(ModerationDecisionRepositoryPort repository, ModerationMetricsService metrics,
      ModerationDecision decision, ModerationDecisionCommand command, boolean replaceLegacy) {
    ModerationDecision stored =
        replaceLegacy
            ? repository.replaceLatest(decision, command.courseId(), command.senderRole(), null)
            : repository.insertCandidate(decision, command.courseId(), command.senderId());
    validate(repository, stored, command);
    if (metrics != null && decision.getIncidentId() != null
        && decision.getIncidentId().equals(stored.getIncidentId())
        && stored.getDecision() == ModerationDecisionEnum.ALLOW
        && DETERMINISTIC.equals(stored.getClassifierUsed())) {
      if (QUOTA_EXHAUSTED.equals(stored.getDegradationReason())) {
        metrics.recordUnverifiedOutage(command.courseId());
      } else {
        metrics.recordUnverifiedNoAi(command.courseId());
      }
    }
    return stored;
  }

  /** Misma clave con otro candidato: no hereda el veredicto anterior. Sin
   * SHA-256 guardado (v1.1) no hay con qué comparar.
   * @param repository durable decisions
   * @param previous decisión vigente de la clave
   * @param command pedido actual */
  static void validate(ModerationDecisionRepositoryPort repository,
      ModerationDecision previous, ModerationDecisionCommand command) {
    if (repository.originConflicts(command.messageId(), command.courseId(), command.senderId())) {
      throw new IdempotencyKeyReusedException();
    }
    ModerationLegacyRules.rejectDifferentCandidate(previous, command);
  }

}
