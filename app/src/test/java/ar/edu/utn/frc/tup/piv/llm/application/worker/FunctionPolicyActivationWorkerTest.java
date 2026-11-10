package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class FunctionPolicyActivationWorkerTest {
  private final FunctionPolicyPort policies = mock(FunctionPolicyPort.class);
  private final FunctionPolicyHistoryPort history = mock(FunctionPolicyHistoryPort.class);
  private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
  private final FunctionPolicyActivationWorker worker = new FunctionPolicyActivationWorker(policies, history,
      new OrganizationScopeContext(), transactions, 5, Clock.fixed(Instant.parse("2026-11-10T00:00:00Z"), ZoneOffset.UTC));

  @Test
  void aFailureInTheCycleIsSwallowedSoTheNextCycleRetries() {
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(policies.lockNextDue(any())).thenThrow(new IllegalStateException("db caída"));

    assertThatCode(worker::applyDue).as("no propaga al scheduler").doesNotThrowAnyException();
    verify(history, never()).append(any(FunctionPolicyHistoryEntry.class));
  }

  @Test
  void nothingDueAppendsNothing() {
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(policies.lockNextDue(any())).thenReturn(Optional.empty());

    worker.applyDue();

    verify(history, never()).append(any(FunctionPolicyHistoryEntry.class));
  }
}
