package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class RagHeartbeatSchedulerTest {
  private final RagIngestionJobWorker worker = mock(RagIngestionJobWorker.class);
  private RagHeartbeatScheduler scheduler;

  @AfterEach
  void tearDown() {
    if (scheduler != null) {
      scheduler.stop();
    }
  }

  @Test
  void renewsTheLeaseUntilStopped() {
    scheduler = new RagHeartbeatScheduler(worker, 20);

    scheduler.start();
    // Late cada 20 ms: con la máquina cargada, al verificar ya puede haber latido varias veces.
    verify(worker, timeout(1000).atLeastOnce()).heartbeatRunningJobs();
    assertThat(scheduler.isRunning()).isTrue();

    scheduler.stop();
    assertThat(scheduler.isRunning()).isFalse();
  }

  @Test
  void aFailingBeatDoesNotStopTheSchedule() {
    scheduler = new RagHeartbeatScheduler(worker, 20);
    doThrow(new RuntimeException("db caída")).doNothing().when(worker).heartbeatRunningJobs();

    scheduler.start();
    verify(worker, timeout(1000).atLeast(2)).heartbeatRunningJobs();

    assertThat(scheduler.isRunning()).isTrue();
  }

  @Test
  void startingTwiceKeepsASingleRunningScheduler() {
    scheduler = new RagHeartbeatScheduler(worker, 20);

    scheduler.start();
    scheduler.start();

    assertThat(scheduler.isRunning()).isTrue();
  }
}
