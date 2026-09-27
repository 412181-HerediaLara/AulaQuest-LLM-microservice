package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationDecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationDecisionResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;

/** Mapeador entre DTOs de API y modelos de aplicación/dominio. */
public final class ModerationApiMapper {

  private ModerationApiMapper() { }

  /**
   * @param request payload de solicitud de decisión de moderación
   * @return el comando de aplicación equivalente
   */
  public static ModerationDecisionCommand toCommand(ModerationDecisionRequest request) {
    return new ModerationDecisionCommand(
        request.messageId(),
        request.courseId(),
        request.senderRole(),
        request.text(),
        request.contextFlags(),
        request.senderId().trim());
  }

  /**
   * @param decision decisión de dominio a exponer
   * @return el payload de respuesta equivalente
   */
  public static ModerationDecisionResponse toResponse(ModerationDecision decision) {
    return new ModerationDecisionResponse(
        new ModerationDecisionResponse.Classification(
            decision.getMessageId(),
            decision.getDecision(),
            decision.getReasonCode(),
            decision.getClassifierUsed()),
        new ModerationDecisionResponse.Outcome(
            decision.getLatencyMs(), decision.getIncidentId(), decision.getDegradationReason()));
  }
}
