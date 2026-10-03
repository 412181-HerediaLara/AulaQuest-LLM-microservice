package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Toma los pedidos de generación de a uno, en el scheduler. */
@Component
@GenerationJobsEnabled
public class GenerationRequestWorker {

  /** Procesa un pedido. */
  private final GenerationJobRunner runner;

  /** @param runnerParam procesa un pedido de la cola */
  public GenerationRequestWorker(GenerationJobRunner runnerParam) {
    this.runner = runnerParam;
  }

  /** Procesa el pedido más viejo que toque; si no hay, espera al próximo ciclo. */
  @Scheduled(fixedDelayString = "${llm.generator.jobs.poll-delay-ms:2000}")
  public void dispatch() {
    runner.runNext();
  }
}
