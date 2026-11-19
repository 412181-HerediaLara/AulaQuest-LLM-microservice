package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationDoubtReleaseService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Libera las notas retenidas cuyo plazo venció (R3), con la nota de la
 * IA sin revisar. Cada liberación es una transacción propia con SKIP
 * LOCKED: las réplicas no se pisan y una falla se reintenta después. */
@Component
public class EvaluationDoubtReleaseWorker {
  /** Logger del worker. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluationDoubtReleaseWorker.class);

  /** Liberación de una nota retenida. */
  private final EvaluationDoubtReleaseService releases;

  /** @param releasesParam liberación de una nota retenida */
  public EvaluationDoubtReleaseWorker(EvaluationDoubtReleaseService releasesParam) {
    this.releases = releasesParam;
  }

  /** Libera, una por una, las notas vencidas. Una falla corta la pasada y
   * la duda sigue abierta: la próxima pasada la reintenta. */
  @Scheduled(fixedDelayString = "${llm.evaluation.review.release-delay-ms:30000}")
  public void releaseDue() {
    try {
      while (releases.releaseNextDue()) {
        Thread.onSpinWait();
      }
    } catch (RuntimeException failure) {
      LOG.error("No se pudo liberar una nota retenida vencida; se reintenta en la próxima pasada [error={}]",
          failure.getClass().getSimpleName());
      LOG.debug("Detalle del fallo al liberar una nota retenida", failure);
    }
  }
}
