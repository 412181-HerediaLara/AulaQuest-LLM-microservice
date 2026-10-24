package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

// Veredicto diferido (H01-05), nunca con el texto del candidato.
// La severidad viaja ya con su nombre del cable (LOW, MEDIUM, HIGH).
/** @param messageId clave de idempotencia del mensaje
 * @param decision veredicto final
 * @param severity severidad final: LOW, MEDIUM o HIGH
 * @param category categoría pública; solo con BLOCK
 * @param decisionId id de la decisión guardada
 * @param resolvedAt momento de la resolución (ahora si falta)
 * @param diagnosticCode optional operational diagnosis */
public record ModerationDecisionResolvedEvent(
    String messageId,
    String decision,
    String severity,
    String category,
    UUID decisionId,
    OffsetDateTime resolvedAt, String diagnosticCode) {

  /** Compatibility constructor preserving the previous event.
   * @param messageId message
   * @param decision verdict
   * @param severity severity
   * @param category category
   * @param decisionId decision
   * @param resolvedAt timestamp */
  public ModerationDecisionResolvedEvent(String messageId, String decision, String severity,
      String category, UUID decisionId, OffsetDateTime resolvedAt) {
    this(messageId, decision, severity, category, decisionId, resolvedAt, null);
  }


  /** Severidades del cable. */
  private static final Set<String> WIRE_SEVERITIES = Set.of("LOW", "MEDIUM", "HIGH");

  /** Exige mensaje, decisión, severidad e id; la categoría va solo con BLOCK;
   * completa la fecha. */
  public ModerationDecisionResolvedEvent {
    if (messageId == null || messageId.isBlank()) {
      throw new IllegalArgumentException("message_id no puede ser nulo ni vacío.");
    }
    boolean block = "BLOCK".equals(decision);
    if (!block && !"ALLOW".equals(decision)) {
      throw new IllegalArgumentException("decision debe ser ALLOW o BLOCK (nunca PENDING).");
    }
    if (severity == null || !WIRE_SEVERITIES.contains(severity)) {
      throw new IllegalArgumentException("severity debe ser LOW, MEDIUM o HIGH.");
    }
    if (block != (category != null)) {
      throw new IllegalArgumentException("category va solo con BLOCK (y siempre con BLOCK).");
    }
    if (category != null && Arrays.stream(ModerationCategory.values())
        .noneMatch(known -> known.name().equals(category))) {
      throw new IllegalArgumentException("category desconocida.");
    }
    if (decisionId == null) {
      throw new IllegalArgumentException("decision_id no puede ser nulo.");
    }
    if (resolvedAt == null) {
      resolvedAt = OffsetDateTime.now();
    }
  }
}
