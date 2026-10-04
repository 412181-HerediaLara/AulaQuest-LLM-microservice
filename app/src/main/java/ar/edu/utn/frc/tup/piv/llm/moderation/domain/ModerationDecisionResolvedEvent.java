package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Veredicto diferido (H01-05), nunca con el texto del candidato.
 * @param messageId clave de idempotencia del mensaje
 * @param decision veredicto final
 * @param severity severidad final
 * @param decisionId id de la decisión guardada
 * @param resolvedAt momento de la resolución (ahora si falta) */
public record ModerationDecisionResolvedEvent(
    String messageId,
    String decision,
    String severity,
    UUID decisionId,
    OffsetDateTime resolvedAt) {

  /** Exige mensaje, decisión e id; completa la fecha. */
  public ModerationDecisionResolvedEvent {
    if (messageId == null || messageId.isBlank()) {
      throw new IllegalArgumentException("message_id no puede ser nulo ni vacío.");
    }
    if (!"ALLOW".equals(decision) && !"BLOCK".equals(decision)) {
      throw new IllegalArgumentException("decision debe ser ALLOW o BLOCK (nunca PENDING).");
    }
    if (severity == null || severity.isBlank()) {
      throw new IllegalArgumentException("severity no puede ser nula.");
    }
    if (decisionId == null) {
      throw new IllegalArgumentException("decisionId no puede ser nulo.");
    }
    if (resolvedAt == null) {
      resolvedAt = OffsetDateTime.now();
    }
  }
}
