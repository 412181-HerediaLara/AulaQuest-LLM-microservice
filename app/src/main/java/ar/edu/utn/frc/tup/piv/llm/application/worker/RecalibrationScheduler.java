package ar.edu.utn.frc.tup.piv.llm.application.worker;

import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Scheduling boundary; the runner enqueues a new run idempotently for each due
 * course. */
@Component
public class RecalibrationScheduler {
  /** Encola las recalibraciones; la implementación real vive en el runner de
   * calibración. */
  private final RecalibrationTrigger trigger;

  /** @param t implementación que efectivamente encola las recalibraciones */
  public RecalibrationScheduler(RecalibrationTrigger t) {
    trigger = t;
  }

  /** Encola idempotentemente una recalibración para cada curso que la tenga
   * vencida este mes. */
  @Scheduled(cron = "${llm.calibrations.monthly-cron:0 0 3 * * *}")
  public void monthly() {
    trigger.enqueueMonthlyDue();
  }

  /** @param deploymentId id del deployment de modelo cuyo cambio dispara */
  public void modelDeploymentChanged(UUID deploymentId) {
    trigger.enqueueForModelChange(deploymentId);
  }

  /** Boundary de encolado, implementado por el runner que ejecuta las
   * recalibraciones. */
  public interface RecalibrationTrigger {
    /** Encola una recalibración para cada curso con recalibración mensual
     * vencida. */
    void enqueueMonthlyDue();

    /** @param deploymentId deployment cuyo cambio dispara la recalibración */
    void enqueueForModelChange(UUID deploymentId);

    /** Un curso cambió de evaluador (por ejemplo, volvió al global): su
     * calibración se hizo con otro modelo, así que hay que recalibrar con el
     * nuevo (decisión del 16/10).
     * @param courseId curso
     * @param deploymentId evaluador que pasa a usar el curso */
    default void enqueueForCourseModelChange(UUID courseId, UUID deploymentId) {
      enqueueForModelChange(deploymentId);
    }
  }
}
