package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContentHash;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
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

  /** BLOCK del respaldo sin IA.
   * @param command candidato, contexto y clave de idempotencia
   * @param latency latencia hasta decidir, en ms
   * @param severity severidad del bloqueo
   * @param category categoría pública
   * @return la decisión, sin persistir */
  static ModerationDecision block(ModerationDecisionCommand command, long latency,
      ModerationSeverity severity, ModerationCategory category) {
    String key = command.messageId();
    LOG.info("Sin IA: el respaldo bloquea idempotency_key='{}' con {} {}.",
        LogSafe.value(key), severity, category);
    return ModerationDecision.verdict(
        key, CLASSIFIER, latency, ContentHash.sha256(command.candidate()),
        new ModerationDecision.Outcome(severity, category));
  }

  /** @param guard guarda de curso; {@code null} si no se cableó
   * @param courseId identificador de la cohorte
   * @return {@code true} si la cohorte opera en modo sin IA */
  static boolean courseWithoutAi(CourseAiGuard guard, String courseId) {
    if (guard == null || courseId == null || courseId.isBlank()) {
      return false;
    }
    try {
      return !guard.allows(UUID.fromString(courseId.trim()));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  /** ALLOW deterministic (severidad BAJA) con log y métrica internos.
   * @param command candidato, contexto y clave de idempotencia
   * @param metrics métricas de moderación; {@code null} si no se cableó
   * @param outage true si el curso tiene IA y faltó la cuota (métrica aparte)
   * @return la decisión, sin persistir */
  static ModerationDecision allow(
      ModerationDecisionCommand command, ModerationMetricsService metrics, boolean outage) {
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
        new ModerationDecision.Outcome(ModerationSeverity.BAJA, null));
  }

  /** PENDING que no se encola en re-moderación con modelo.
   * @param command candidato, contexto y clave de idempotencia
   * @param category categoría del PENDING, o {@code null}
   * @return la decisión, sin persistir */
  static ModerationDecision pending(ModerationDecisionCommand command, String category) {
    ModerationDecision base =
        ModerationDecision.pending(
            command.messageId(),
            new ModerationDecision.ClassifierRun(
                ModerationReasonCode.ENGINE_UNAVAILABLE, "none", 0L),
            ContentHash.sha256(command.candidate()),
            ModerationReasonCode.CONTEXTUAL_UNAVAILABLE);
    return category == null ? base : base.withCategory(category);
  }
}
