package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.FallbackVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Piezas de la moderación sin IA (curso sin IA, IA fuera de servicio o corte
 * pasajero): solo detectores deterministas. Arma las decisiones; las persiste
 * el caso de uso. */
final class NoAiModeration {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(NoAiModeration.class);
  /** classifier_used de las decisiones deterministas (contrato §3.3). */
  private static final String CLASSIFIER = "deterministic";

  private NoAiModeration() { }

  /** @param command candidato, contexto y clave de idempotencia
   * @param latency latencia hasta decidir, en ms
   * @param severity severidad del bloqueo
   * @param category categoría pública
   * @param degradationReason motivo de degradación, o {@code null}
   * @return la decisión, sin persistir */
  static ModerationDecision block(ModerationDecisionCommand command, long latency,
      ModerationSeverity severity, ModerationCategory category, String degradationReason) {
    String key = command.messageId();
    LOG.info("Sin IA: el respaldo bloquea idempotency_key='{}' con {} {}.",
        LogSafe.value(key), severity, category);
    return ModerationDecision.verdict(
        key, CLASSIFIER, latency, ContentHash.sha256(command.candidate()),
        new ModerationDecision.Outcome(severity, category))
        .withDegradationReason(degradationReason);
  }

  /** @param command candidato, contexto y clave de idempotencia
   * @param latency latencia hasta decidir, en ms
   * @param verdict resultado del respaldo
   * @param degradationReason motivo, o {@code null}
   * @return la decisión de bloqueo, o vacío si el veredicto no bloquea */
  static Optional<ModerationDecision> blockFor(
      ModerationDecisionCommand command, long latency, FallbackVerdict verdict,
      String degradationReason) {
    return switch (verdict) {
      case THREAT -> Optional.of(block(
          command, latency, ModerationSeverity.ALTA, ModerationCategory.THREAT,
          degradationReason));
      case HATE -> Optional.of(block(
          command, latency, ModerationSeverity.ALTA, ModerationCategory.OFFENSIVE,
          degradationReason));
      case INSULT -> Optional.of(block(
          command, latency, ModerationSeverity.MEDIA, ModerationCategory.OFFENSIVE,
          degradationReason));
      case SELF_HARM, NONE -> Optional.empty();
    };
  }

  /** Modo resuelto de la cohorte. Sin guarda, sin curso o con id inválido
   * devuelve {@code AI_ENABLED} para no alterar el camino previo.
   * @param guard guarda de curso; {@code null} si no se cableó
   * @param courseId identificador de la cohorte
   * @return el modo resuelto, nunca {@code null} */
  static CourseAiMode courseMode(CourseAiGuard guard, String courseId) {
    if (guard == null || courseId == null || courseId.isBlank()) {
      return CourseAiMode.AI_ENABLED;
    }
    try {
      return guard.modeOf(UUID.fromString(courseId.trim()));
    } catch (IllegalArgumentException e) {
      return CourseAiMode.AI_ENABLED;
    }
  }

  /** @param mode modo resuelto de la cohorte, o {@code null}
   * @return {@code NO_AI} o {@code UNKNOWN} para auditar el motivo; {@code null}
   *     en cualquier otro caso (curso con IA o estado no consultado) */
  static String degradationReason(CourseAiMode mode) {
    return mode == CourseAiMode.NO_AI || mode == CourseAiMode.UNKNOWN ? mode.name() : null;
  }

  /** ALLOW deterministic (severidad BAJA) con log y métrica internos.
   * @param command candidato, contexto y clave de idempotencia
   * @param metrics métricas de moderación; {@code null} si no se cableó
   * @param outage true si el curso tiene IA y faltó la cuota (métrica aparte)
   * @param degradationReason motivo de degradación, o {@code null}
   * @return la decisión, sin persistir */
  static ModerationDecision allow(
      ModerationDecisionCommand command, ModerationMetricsService metrics, boolean outage,
      String degradationReason) {
    String key = command.messageId();
    LOG.info(
        "Moderación sin IA: ALLOW deterministic para idempotency_key='{}', course_cohort_id='{}',"
            + " unverified_no_ai=true, outage={}",
        LogSafe.value(key), LogSafe.value(command.courseId()), outage);
    if (metrics != null && outage) {
      metrics.recordUnverifiedOutage(command.courseId());
    } else if (metrics != null) {
      metrics.recordUnverifiedNoAi(command.courseId());
    }
    return ModerationDecision.verdict(
        key,
        CLASSIFIER,
        0L,
        ContentHash.sha256(command.candidate()),
        new ModerationDecision.Outcome(ModerationSeverity.BAJA, null))
        .withDegradationReason(degradationReason);
  }

  /** PENDING que no se encola en re-moderación con modelo.
   * @param command candidato, contexto y clave de idempotencia
   * @param category categoría del PENDING, o {@code null}
   * @param degradationReason motivo de degradación, o {@code null} para el
   *     motivo contextual histórico
   * @return la decisión, sin persistir */
  static ModerationDecision pending(
      ModerationDecisionCommand command, String category, String degradationReason) {
    ModerationDecision base =
        ModerationDecision.pending(
            command.messageId(),
            new ModerationDecision.ClassifierRun(
                ModerationReasonCode.ENGINE_UNAVAILABLE, "none", 0L),
            ContentHash.sha256(command.candidate()),
            degradationReason == null
                ? ModerationReasonCode.CONTEXTUAL_UNAVAILABLE
                : degradationReason);
    return category == null ? base : base.withCategory(category);
  }
}
