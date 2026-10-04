package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Veredicto diferido (H01-05), nunca con el texto del candidato.
 * @param messageId clave de idempotencia del mensaje
 * @param decision veredicto final
 * @param severity severidad final
 * @param decisionId id de la decisión (se genera si falta)
 * @param resolvedAt momento de la resolución (ahora si falta) */
public record ModerationDecisionResolvedEvent(
    String messageId,
    String decision,
    String severity,
    UUID decisionId,
    OffsetDateTime resolvedAt) {

  /** Exige mensaje y decisión; completa id y fecha. */
  public ModerationDecisionResolvedEvent {
    if (messageId == null || messageId.isBlank()) {
      throw new IllegalArgumentException("message_id no puede ser nulo ni vacío.");
    }
    if (decision == null || decision.isBlank()) {
      throw new IllegalArgumentException("decision no puede ser nula.");
    }
    if (decisionId == null) {
      decisionId = UUID.randomUUID();
    }
    if (resolvedAt == null) {
      resolvedAt = OffsetDateTime.now();
    }
  }
}
