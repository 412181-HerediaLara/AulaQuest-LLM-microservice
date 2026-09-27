package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import org.springframework.stereotype.Component;

/** Delegado/Alias de {@link ModerationEvidencePurgeJob} conforme a la traza
 * formal de la Tarea SMART T2 (LLM-S13-H02). */
@Component
public class ModerationDataPurgeJob {

  /** Job programado que ejecuta la purga periódica real. */
  private final ModerationEvidencePurgeJob delegate;
  /** Servicio que ejecuta la purga bajo demanda. */
  private final ModerationPurgeService purgeService;

  /** @param delegateParam job programado que ejecuta la purga periódica real
   * @param purgeServiceParam servicio que ejecuta la purga bajo demanda */
  public ModerationDataPurgeJob(
      ModerationEvidencePurgeJob delegateParam, ModerationPurgeService purgeServiceParam) {
    this.delegate = delegateParam;
    this.purgeService = purgeServiceParam;
  }

  /** Delega la ejecución programada de la purga en {@link
   * ModerationEvidencePurgeJob}. No pensado para extensión: subclases deben
   * seguir delegando en el job real. */
  public void run() {
    delegate.executePurge();
  }

  /** Ejecuta la purga de evidencia expirada bajo demanda. No pensado para
   * extensión: subclases deben seguir delegando en {@link
   * ModerationPurgeService}.
   * @return el resumen de la ejecución de purga */
  public ModerationPurgeService.PurgeExecutionSummary purgeNow() {
    return purgeService.purgeExpiredEvidence();
  }
}
