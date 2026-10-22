package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.PracticalChangeSetJobRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Takes ChangeSet requests one at a time from the scheduler. */
@Component
public class AuthoringRequestWorker {
  /** Processes one request. */
  private final PracticalChangeSetJobRunner runner;

  /** @param runnerParam processes a queue request */
  public AuthoringRequestWorker(PracticalChangeSetJobRunner runnerParam) {
    this.runner = runnerParam;
  }

  /** Processes the oldest due request; when none is due, waits for the next cycle. */
  @Scheduled(
      initialDelayString = "${llm.authoring.poll-delay-ms:2000}",
      fixedDelayString = "${llm.authoring.poll-delay-ms:2000}")
  public void dispatch() {
    runner.runNext();
  }
}
