package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

/** @param messageId clave de idempotencia
 * @param outcome veredicto funcional
 * @param decisionId id público
 * @param resolvedAt instante de resolución
 * @param diagnosticCode diagnóstico opcional */
public record ModerationDecisionResolvedEvent(
    String messageId, Verdict outcome, UUID decisionId, OffsetDateTime resolvedAt, String diagnosticCode) {
  /** Severidades del contrato. */
  private static final Set<String> WIRE_SEVERITIES = Set.of("LOW", "MEDIUM", "HIGH");

  /** @param decision ALLOW o BLOCK
   * @param severity LOW, MEDIUM o HIGH
   * @param category categoría pública del bloqueo */
  public record Verdict(String decision, String severity, String category) { }

  /** @param messageIdParam clave
   * @param decision veredicto
   * @param severity severidad
   * @param category categoría
   * @param decisionIdParam id público
   * @param resolvedAtParam instante */
  public ModerationDecisionResolvedEvent(String messageIdParam, String decision, String severity,
      String category, UUID decisionIdParam, OffsetDateTime resolvedAtParam) {
    this(messageIdParam, new Verdict(decision, severity, category), decisionIdParam, resolvedAtParam, null);
  }

  /** @param code diagnóstico opcional
   * @return evento con el mismo resultado y fecha */
  public ModerationDecisionResolvedEvent withDiagnostic(String code) {
    return new ModerationDecisionResolvedEvent(messageId, outcome, decisionId, resolvedAt, code);
  }

  /** @return veredicto funcional */
  public String decision() {
    return outcome.decision();
  }

  /** @return severidad del contrato */
  public String severity() {
    return outcome.severity();
  }

  /** @return categoría pública */
  public String category() {
    return outcome.category();
  }

  /** Exige mensaje, decisión, severidad e id; la categoría va solo con BLOCK;
   * completa la fecha. */
  public ModerationDecisionResolvedEvent {
    java.util.Objects.requireNonNull(outcome, "outcome");
    String decision = outcome.decision();
    String severity = outcome.severity();
    String category = outcome.category();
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
