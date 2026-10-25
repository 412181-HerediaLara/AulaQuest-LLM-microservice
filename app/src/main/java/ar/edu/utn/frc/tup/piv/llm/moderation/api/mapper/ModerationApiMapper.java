package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ContextMessageRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationDecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationDecisionResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import java.util.List;
import java.util.Map;

/** Mapeador entre DTOs de API y modelos de aplicación/dominio.
 *
 * <p>Contrato 1.2.0 (H03-01): {@code candidate} y {@code context} del request
 * alimentan el caso de uso del candidato; la respuesta lleva decisión,
 * severidad, id, proveedor y latencia. */
public final class ModerationApiMapper {

  private ModerationApiMapper() { }

  /** @param request request del contrato 1.2.0
   * @return comando de aplicación con el candidato y su contexto */
  public static ModerationDecisionCommand toCommand(ModerationDecisionRequest request) {
    List<ContextMessage> context =
        request.context() == null
            ? List.of()
            : request.context().stream().map(ModerationApiMapper::toDomain).toList();
    return new ModerationDecisionCommand(
        request.idempotencyKey(),
        request.origin().courseCohortId(),
        new ModerationDecisionCommand.Sender(null, request.origin().senderId()),
        request.candidate(),
        Map.of(),
        context);
  }

  /** @param message mensaje de contexto del request
   * @return mensaje de contexto de dominio */
  private static ContextMessage toDomain(ContextMessageRequest message) {
    return new ContextMessage(
        message.position() == null ? 0 : message.position(), message.senderId(), message.text());
  }

  /** PENDING_REVIEW del flujo v1.1 se informa como PENDING (contrato 1.2.0).
   * @param decision decisión de dominio
   * @return respuesta del contrato 1.2.0 */
  public static ModerationDecisionResponse toResponse(ModerationDecision decision) {
    boolean pending =
        decision.getDecision() == ModerationDecisionEnum.PENDING
            || decision.getDecision() == ModerationDecisionEnum.PENDING_REVIEW;
    return new ModerationDecisionResponse(
        pending ? ModerationDecisionEnum.PENDING : decision.getDecision(),
        ModerationSeverity.toWire(decision.getSeverity()),
        categoryOf(decision),
        decision.getIncidentId(),
        pending ? null : decision.getClassifierUsed(),
        decision.getLatencyMs()).withDiagnostic(diagnosticOf(decision));
  }

  private static String diagnosticOf(ModerationDecision decision) {
    String reason = decision.getDegradationReason();
    return reason == null ? null : switch (reason) {
      case "UNKNOWN" -> "COURSE_AI_MODE_UNKNOWN";
      case "CONTEXTUAL_UNAVAILABLE" -> "PROVIDER_UNAVAILABLE";
      case "NO_AI", "QUOTA_EXHAUSTED", "COURSE_AI_MODE_UNKNOWN", "TIMEOUT", "CIRCUIT_OPEN",
          "INVALID_MODEL_RESPONSE", "PROVIDER_UNAVAILABLE", "PROVIDER_RATE_LIMITED", "PROVIDER_REJECTED",
          "MODEL_NOT_CONFIGURED", "CREDENTIAL_UNAVAILABLE", "TECHNICAL_FAILURE", "RETRIES_EXHAUSTED", "TTL_EXPIRED" -> reason;
      default -> "TECHNICAL_FAILURE";
    };
  }

  /** Solo un BLOCK lleva categoría. Un BLOCK guardado antes de V74 no la tiene:
   * se informa OTHER, que es "sin categoría reconocible", y no se inventa otra.
   * @param decision decisión de dominio
   * @return categoría pública, o {@code null} si no es BLOCK */
  private static String categoryOf(ModerationDecision decision) {
    if (decision.getDecision() != ModerationDecisionEnum.BLOCK) {
      return null;
    }
    return decision.getCategory() != null
        ? decision.getCategory()
        : ModerationCategory.OTHER.name();
  }
}
