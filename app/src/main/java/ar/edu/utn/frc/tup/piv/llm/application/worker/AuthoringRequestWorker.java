package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.PracticalChangeSetJobRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Toma los pedidos de ChangeSet de a uno en el scheduler. */
@Component
public class AuthoringRequestWorker {
  /** Procesa un pedido. */
  private final PracticalChangeSetJobRunner runner;

  /** @param runnerParam procesa un pedido de la cola */
  public AuthoringRequestWorker(PracticalChangeSetJobRunner runnerParam) {
    this.runner = runnerParam;
  }

  /** Procesa el pedido más viejo que toque; si no hay, espera al próximo ciclo. */
  @Scheduled(
      initialDelayString = "${llm.authoring.poll-delay-ms:2000}",
      fixedDelayString = "${llm.authoring.poll-delay-ms:2000}")
  public void dispatch() {
    runner.runNext();
  }
}
