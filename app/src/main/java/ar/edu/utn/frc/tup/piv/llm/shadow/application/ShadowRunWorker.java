package ar.edu.utn.frc.tup.piv.llm.shadow.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Toma corridas de shadow de a una y las ejecuta. Corre en el scheduler, nunca
 * en un request, y se apaga con {@code llm.shadow.enabled=false} (kill switch:
 * el shadow duplica llamadas al proveedor). */
@Component
@ConditionalOnProperty(
    prefix = "llm.shadow",
    name = "enabled",
    havingValue = "true",
    matchIfMissing = true)
public class ShadowRunWorker {
  /** Fuente de corridas encoladas y destino del borrado por retención. */
  private final ShadowRunStore store;
  /** Ejecuta la corrida reclamada. */
  private final ShadowEvaluationRunner runner;
  /** Días de retención de corridas terminadas antes de purgarse. */
  private final int retentionDays;
  /** Organización del curso de la corrida mientras se ejecuta. */
  private final RowOrganizationScope rows;

  /** @param storeParam fuente de corridas encoladas y destino del borrado
   * @param runnerParam ejecutor de la corrida reclamada
   * @param retentionDaysParam días de retención de corridas terminadas
   * @param rowsParam organización del curso de cada corrida */
  public ShadowRunWorker(
      ShadowRunStore storeParam,
      ShadowEvaluationRunner runnerParam,
      @Value("${llm.shadow.retention-days:30}") int retentionDaysParam,
      RowOrganizationScope rowsParam) {
    this.store = storeParam;
    this.runner = runnerParam;
    this.retentionDays = retentionDaysParam;
    this.rows = rowsParam;
  }

  /** Reclama la corrida QUEUED más vieja, si hay alguna, y la ejecuta. No hay
   * puntos de extensión pensados para subclases. */
  @Scheduled(fixedDelayString = "${llm.shadow.dispatch-delay-ms:2000}")
  public void dispatch() {
    store.claimNextQueued().ifPresent(run -> {
      // Los modelos son los de la organización del curso. Sin ella corre sin
      // organización: no hay key que valga y el runner cierra la corrida.
      if (rows.organizationOf(null, run.identity().courseId()).isEmpty()) {
        runner.execute(run.id());
      } else {
        rows.run(run.identity().courseId(), () -> runner.execute(run.id()));
      }
    });
  }

  /** Los resultados son datos derivados de conversaciones reales: se borran
   * pasado el plazo. */
  @Scheduled(cron = "${llm.shadow.purge-cron:0 30 3 * * *}")
  public void purge() {
    store.purgeFinishedBefore(retentionDays);
  }
}
