package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiHoldPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** El vencimiento (fase 4a): cada fila vencida se anuncia como agotada bajo su organización, una por transacción;
 * sin filas vencidas corta, y una fila que falla no se reintenta en la misma pasada. */
class AiHoldExpiryWorkerTest {
  private static final UUID ORG = UUID.randomUUID();

  private final AiHoldPort holds = mock(AiHoldPort.class);
  private final EvaluationOutcomeRecorder recorder = mock(EvaluationOutcomeRecorder.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
  private final AiHoldExpiryWorker worker = new AiHoldExpiryWorker(holds, recorder, organizations, transactions, 5);

  AiHoldExpiryWorkerTest() {
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(organizations.bindOrganization(any())).thenReturn(mock(OrganizationScopeContext.Binding.class));
  }

  private static DeferredRetryEntry entry() {
    return new DeferredRetryEntry(new DeferredRetryAttempt(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
        UUID.randomUUID(), null, null), 0, "RETRY_EXHAUSTED", null, ORG);
  }

  @Test
  void everyExpiredRowIsAnnouncedAsExhaustedUnderItsOrganizationOneAtATime() {
    var first = entry();
    var second = entry();
    when(holds.expireEvaluations(1)).thenReturn(List.of(first)).thenReturn(List.of(second)).thenReturn(List.of());

    worker.expire();

    verify(recorder).recordRetryExhausted(first);
    verify(recorder).recordRetryExhausted(second);
    verify(organizations, times(2)).bindOrganization(ORG);
    verify(holds, times(3)).expireEvaluations(1);
  }

  @Test
  void withNothingExpiredItDoesNothing() {
    when(holds.expireEvaluations(1)).thenReturn(List.of());

    worker.expire();

    verify(recorder, never()).recordRetryExhausted(any());
  }

  @Test
  void aRowThatFailsToAnnounceStopsThePassAndRollsBackSoItStaysHeld() {
    var broken = entry();
    when(holds.expireEvaluations(1)).thenReturn(List.of(broken));
    doThrow(new IllegalStateException("outbox caído")).when(recorder).recordRetryExhausted(broken);

    worker.expire();

    verify(holds, times(1)).expireEvaluations(1);
    verify(transactions).rollback(any());
  }

  @Test
  void thePassIsBoundedByTheBatchSize() {
    var row = entry();
    when(holds.expireEvaluations(1)).thenReturn(List.of(row));

    worker.expire();

    verify(recorder, times(5)).recordRetryExhausted(row);
  }

  // Adenda §6.10: un aviso por curso y pasada con cuántas evaluaciones pasaron a manual.
  @Test
  void theExpiredRowsOfACourseAreAnnouncedAsOneNoticeWithTheirCount() {
    var notices = mock(TeacherNoticePort.class);
    worker.setNotices(notices);
    UUID course = UUID.randomUUID();
    var first = entryOf(course);
    var second = entryOf(course);
    var other = entryOf(UUID.randomUUID());
    when(holds.expireEvaluations(1)).thenReturn(List.of(first)).thenReturn(List.of(second))
        .thenReturn(List.of(other)).thenReturn(List.of());

    worker.expire();

    verify(notices).gradingMovedToManual(eq(ORG), eq(course), eq(ModelFunction.EVALUATOR), eq(2), anyString());
    verify(notices).gradingMovedToManual(eq(ORG), eq(other.attempt().courseCohortId()), eq(ModelFunction.EVALUATOR),
        eq(1), anyString());
  }

  @Test
  void nothingExpiredNotifiesNobodyAndAFailingNoticeDoesNotUndoTheExpiry() {
    var notices = mock(TeacherNoticePort.class);
    worker.setNotices(notices);
    when(holds.expireEvaluations(1)).thenReturn(List.of());
    worker.expire();
    verify(notices, never()).gradingMovedToManual(any(), any(), any(), anyInt(), anyString());

    var row = entry();
    when(holds.expireEvaluations(1)).thenReturn(List.of(row)).thenReturn(List.of());
    doThrow(new IllegalStateException("outbox caído")).when(notices)
        .gradingMovedToManual(any(), any(), any(), anyInt(), anyString());

    worker.expire();

    verify(recorder).recordRetryExhausted(row);
  }

  private static DeferredRetryEntry entryOf(UUID course) {
    return new DeferredRetryEntry(new DeferredRetryAttempt(UUID.randomUUID(), course, UUID.randomUUID(),
        UUID.randomUUID(), null, null), 0, "RETRY_EXHAUSTED", null, ORG);
  }
}
