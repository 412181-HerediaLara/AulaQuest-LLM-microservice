package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Idempotently resumes only evaluations whose challenge recovered a valid
 * active calibration. */
@Component
public class PendingEvaluationWorker {
  /** Servicio que sabe qué evaluaciones pendientes ya pueden reanudarse. */
  private final CalibrationWorkflowService workflow;

  /** @param w servicio de flujo de calibración usado para reanudar */
  public PendingEvaluationWorker(CalibrationWorkflowService w) {
    workflow = w;
  }

  /** Reanuda, una por una, todas las evaluaciones pendientes que ya pueden
   * avanzar. */
  @Scheduled(fixedDelayString = "${llm.evaluations.resume-delay-ms:5000}")
  public void resume() {
    while (workflow.resumeNext()) {
      Thread.onSpinWait();
    }
  }
}
