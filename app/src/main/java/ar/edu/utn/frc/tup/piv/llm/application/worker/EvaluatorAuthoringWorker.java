package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Corre los trabajos del asistente del evaluador de a uno y purga los
 * cerrados hace más de 7 días (su entrada ya se borró al cerrarlos). */
@Component
@DetailedPromptEnabled
public class EvaluatorAuthoringWorker {
  /** Antigüedad a partir de la cual se borra un trabajo cerrado. */
  static final Duration RETENTION = Duration.ofDays(7);
  /** Logger del worker. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluatorAuthoringWorker.class);

  /** Corre un trabajo. */
  private final AuthoringJobRunner runner;
  /** Cola de trabajos, para la purga. */
  private final AuthoringJobStore store;

  /** @param runnerParam corre un trabajo de la cola
   * @param storeParam cola de trabajos */
  public EvaluatorAuthoringWorker(AuthoringJobRunner runnerParam, AuthoringJobStore storeParam) {
    this.runner = runnerParam;
    this.store = storeParam;
  }

  /** Corre el trabajo más viejo que toque; si no hay, espera al próximo ciclo. */
  @Scheduled(
      initialDelayString = "${llm.evaluation.detailed-prompt.poll-delay-ms:2000}",
      fixedDelayString = "${llm.evaluation.detailed-prompt.poll-delay-ms:2000}")
  public void dispatch() {
    runner.runNext();
  }

  /** Borra los trabajos cerrados hace más de 7 días. */
  @Scheduled(cron = "${llm.evaluation.detailed-prompt.purge-cron:0 40 3 * * *}")
  public void purge() {
    int purged = store.purgeFinishedBefore(RETENTION);
    if (purged > 0) {
      LOG.info("Trabajos del asistente purgados: {}", purged);
    }
  }
}
