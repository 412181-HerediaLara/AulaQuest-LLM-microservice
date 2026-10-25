package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Nadie pudo resolver el candidato: agotó los reintentos o superó el TTL.
 * Chat lo manda a revisión manual del docente. Nunca lleva texto.
 * @param messageId clave de idempotencia del mensaje
 * @param decisionId id de la decisión PENDING que quedó sin resolver
 * @param expiredAt momento del vencimiento (ahora si falta)
 * @param diagnosticCode optional terminal diagnosis */
public record ModerationDecisionExpiredEvent(
    String messageId, UUID decisionId, OffsetDateTime expiredAt, String diagnosticCode) {

  /** Compatibility constructor.
   * @param messageIdParam message
   * @param decisionIdParam decision
   * @param expiredAtParam timestamp */
  public ModerationDecisionExpiredEvent(String messageIdParam, UUID decisionIdParam, OffsetDateTime expiredAtParam) {
    this(messageIdParam, decisionIdParam, expiredAtParam, null);
  }


  /** Exige mensaje e id; completa la fecha. */
  public ModerationDecisionExpiredEvent {
    if (messageId == null || messageId.isBlank()) {
      throw new IllegalArgumentException("message_id no puede ser nulo ni vacío.");
    }
    if (decisionId == null) {
      throw new IllegalArgumentException("decision_id no puede ser nulo.");
    }
    if (expiredAt == null) {
      expiredAt = OffsetDateTime.now();
    }
  }
}
