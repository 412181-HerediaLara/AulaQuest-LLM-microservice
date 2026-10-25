package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;

/** Reglas de compatibilidad con las decisiones v1.1 sin severidad. */
final class ModerationLegacyRules {

  private ModerationLegacyRules() { }

  static boolean isAllow(ModerationDecision previous) {
    return previous.getSeverity() == null
        && previous.getDecision() == ModerationDecisionEnum.ALLOW;
  }

  static boolean isBlock(ModerationDecision previous) {
    return previous.getSeverity() == null
        && previous.getDecision() == ModerationDecisionEnum.BLOCK;
  }

  static void rejectDifferentCandidate(
      ModerationDecision previous, ModerationDecisionCommand command) {
    String stored = previous.getContentHash();
    if (ContentHash.isSha256(stored) && !stored.equals(ContentHash.sha256(command.candidate()))) {
      throw new IdempotencyKeyReusedException();
    }
  }
}
