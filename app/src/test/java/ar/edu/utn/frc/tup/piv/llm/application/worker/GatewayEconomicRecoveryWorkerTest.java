package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GatewayEconomicRecoveryWorkerTest {
  @Test
  void disabledByDefaultAndInvalidBatchFailsBeforeScheduling() {
    new ApplicationContextRunner().withUserConfiguration(GatewayEconomicRecoveryWorker.class)
        .run(context -> assertThat(context).doesNotHaveBean(GatewayEconomicRecoveryWorker.class));
    for (int batch : new int[] {0, 501}) {
      assertThatThrownBy(() -> new GatewayEconomicRecoveryWorker(null, null, null, batch, 30000))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new GatewayEconomicRecoveryWorker(null, null, null, 100, 999))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void failureOfOnePhaseDoesNotPreventTheOtherOrTheNextTick() {
    var physical = mock(PhysicalAttemptPort.class);
    var ledger = mock(EconomicLedgerPort.class);
    var meters = new SimpleMeterRegistry();
    when(physical.recoverPhysical(10)).thenThrow(new IllegalStateException("synthetic"));
    when(ledger.recover(10)).thenReturn(1, 0);
    var worker = new GatewayEconomicRecoveryWorker(physical, ledger, meters, 10, 30000);
    worker.tick();
    worker.tick();
    verify(ledger, times(2)).recover(10);
    assertThat(meters.get("llm.gateway.economy.recovery.examined").tag("phase", "LOGICAL").counter().count()).isEqualTo(1);
    assertThat(meters.get("llm.gateway.economy.recovery.failures").counter().count()).isEqualTo(2);
    verifyNoMoreInteractions(ledger);
    meters.close();
  }

  @Test
  void concurrentLocalTicksDoNotOverlapAndACompletedTickCanRunAgain() throws Exception {
    var physical = mock(PhysicalAttemptPort.class);
    var ledger = mock(EconomicLedgerPort.class);
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    when(physical.recoverPhysical(1)).thenAnswer(invocation -> {
      entered.countDown();
      assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
      return 0;
    });
    var meters = new SimpleMeterRegistry();
    try (var threads = Executors.newSingleThreadExecutor()) {
      var worker = new GatewayEconomicRecoveryWorker(physical, ledger, meters, 1, 1000);
      var running = threads.submit(worker::tick);
      assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
      try {
        worker.tick();
        verify(physical).recoverPhysical(1);
      } finally {
        release.countDown();
      }
      running.get(10, TimeUnit.SECONDS);
      worker.tick();
      verify(ledger, times(2)).recover(1);
    } finally {
      meters.close();
    }
  }
}
