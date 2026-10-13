package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Job programado asíncrono para la purga periódica de evidencia de moderación
 * (LLM-S13-H02 / T2). Corre típicamente en horario nocturno (ej. diario a las
 * 03:00 AM) configurable por propiedad cron. */
@Component
// Misma precedencia que cron y días: primero moderation.retention.*,
// si falta la del application.yml (llm.moderation.retention.*).
// Activa por defecto.
@ConditionalOnExpression(
    "${moderation.retention.enabled:${llm.moderation.retention.enabled:true}}")
public class ModerationEvidencePurgeJob {

  /** Logger de la clase. */
  private static final Logger LOG = LoggerFactory.getLogger(ModerationEvidencePurgeJob.class);

  /** Servicio que ejecuta la purga de evidencia expirada. */
  private final ModerationPurgeService purgeService;

  /** @param purgeServiceParam servicio que ejecuta la purga de evidencia */
  public ModerationEvidencePurgeJob(ModerationPurgeService purgeServiceParam) {
    this.purgeService = purgeServiceParam;
  }

  /** Ejecuta la purga programada, registrando el resultado o cualquier error sin
   * propagarlo (para no interrumpir el scheduler). No pensado. */
  @Scheduled(cron = "${moderation.retention.cron:${llm.moderation.retention.cron:0 0 3 * * *}}")
  public void executePurge() {
    LOG.info("Starting scheduled moderation evidence purge job...");
    try {
      ModerationPurgeService.PurgeExecutionSummary summary = purgeService.purgeExpiredEvidence();
      LOG.info(
          "Scheduled moderation evidence purge job finished successfully: {} incidents, {}"
              + " decisions",
          summary.incidentsPurged(),
          summary.decisionsPurged());
    } catch (Exception e) {
      LOG.error("Error executing scheduled moderation evidence purge job", e);
    }
  }
}
