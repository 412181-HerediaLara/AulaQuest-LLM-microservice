package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingFallback;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import java.math.BigDecimal;
import java.util.UUID;
import org.mockito.ArgumentCaptor;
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

  // Adenda §6.8: al aplicarse el cambio vencido avisa a los dueños y al ADMIN que lo pidió.
  @Test
  void anAppliedChangeNotifiesTheOwnersAndTheAdminThatRequestedIt() {
    var notices = mock(TeacherNoticePort.class);
    worker.setNotices(notices);
    UUID org = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    Instant due = Instant.parse("2026-11-09T00:00:00Z");
    var base = FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.TUTOR);
    var pending = new PendingModeChange(FunctionMode.OFF, due, admin, due.minusSeconds(60));
    var policy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, base.mode(), false, null, null,
        base.aiHoldHours(), pending, 1, admin, due);
    var applied = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.OFF, false, null, null,
        base.aiHoldHours(), null, 2, admin, due);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(policies.lockNextDue(any())).thenReturn(Optional.of(policy)).thenReturn(Optional.empty());
    when(policies.applyPending(org, ModelFunction.TUTOR, 1)).thenReturn(applied);

    worker.applyDue();

    verify(notices).modeChanged(org, ModelFunction.TUTOR, FunctionMode.OFF, admin, 2);
    verify(notices, never()).returnedToOrganization(any(), any(), anyInt());
  }

  @Test
  void withoutNoticesTheChangeIsStillApplied() {
    UUID org = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    Instant due = Instant.parse("2026-11-09T00:00:00Z");
    var base = FunctionAvailabilityPolicy.defaultFor(org, ModelFunction.TUTOR);
    var policy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, base.mode(), false, null, null,
        base.aiHoldHours(), new PendingModeChange(FunctionMode.OFF, due, admin, due), 1, admin, due);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(policies.lockNextDue(any())).thenReturn(Optional.of(policy)).thenReturn(Optional.empty());
    when(policies.applyPending(org, ModelFunction.TUTOR, 1)).thenReturn(policy);

    worker.applyDue();

    verify(history).append(any(FunctionPolicyHistoryEntry.class));
  }

  @Test
  void aScheduledFallbackThatTurnsOnIsLoggedAndWakesWhatWasHeld() {
    var wakeup = mock(AiHoldWakeup.class);
    worker.setWakeup(wakeup);
    UUID org = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    Instant due = Instant.parse("2026-11-09T00:00:00Z");
    var fallback = new PendingFallback(true, new BigDecimal("5"), FallbackCapPeriod.MONTH);
    var policy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.ORGANIZATION, false, null,
        null, 72, new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, due, admin, due, fallback), 1, admin, due);
    var applied = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, true,
        new BigDecimal("5"), FallbackCapPeriod.MONTH, 72, null, 2, null, due);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(policies.lockNextDue(any())).thenReturn(Optional.of(policy)).thenReturn(Optional.empty());
    when(policies.applyPending(org, ModelFunction.TUTOR, 1)).thenReturn(applied);

    worker.applyDue();

    var entry = ArgumentCaptor.forClass(FunctionPolicyHistoryEntry.class);
    verify(history).append(entry.capture());
    assertThat(entry.getValue().fallbackToOrganization()).as("el respaldo aplicado").isTrue();
    assertThat(entry.getValue().fallbackCapUsd()).isEqualByComparingTo("5");
    verify(wakeup).review();
  }

  @Test
  void aScheduledChangeThatKeepsTheFallbackOffDoesNotWakeAnything() {
    var wakeup = mock(AiHoldWakeup.class);
    worker.setWakeup(wakeup);
    UUID org = UUID.randomUUID();
    UUID admin = UUID.randomUUID();
    Instant due = Instant.parse("2026-11-09T00:00:00Z");
    var policy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.ORGANIZATION, false, null,
        null, 72, new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, due, admin, due,
            new PendingFallback(false, null, null)), 1, admin, due);
    var applied = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, false,
        null, null, 72, null, 2, null, due);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(policies.lockNextDue(any())).thenReturn(Optional.of(policy)).thenReturn(Optional.empty());
    when(policies.applyPending(org, ModelFunction.TUTOR, 1)).thenReturn(applied);

    worker.applyDue();

    verify(wakeup, never()).review();
  }

  @Test
  void applyingACourseChangeWakesHeldJobs() {
    var courses = mock(CourseFunctionPolicyPort.class);
    var wakeup = mock(AiHoldWakeup.class);
    worker.setCoursePolicies(courses);
    worker.setWakeup(wakeup);
    UUID org = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    Instant due = Instant.parse("2026-11-09T00:00:00Z");
    var policy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.OFF, false, null, null,
        72, new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, due, org, due), 1, org, due);
    var exception = new CourseFunctionPolicyException(org, course, ModelFunction.TUTOR, policy, true, false,
        null, null, null);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(policies.lockNextDue(any())).thenReturn(Optional.empty());
    when(courses.lockNextDue(any())).thenReturn(Optional.of(exception)).thenReturn(Optional.empty());
    when(courses.applyPending(any())).thenReturn(exception);
    worker.applyDue();
    verify(wakeup).review();
  }

  @Test
  void applyingRemovalNotifiesTheCurrentOrganizationMode() {
    var courses = mock(CourseFunctionPolicyPort.class);
    var notices = mock(TeacherNoticePort.class);
    worker.setCoursePolicies(courses);
    worker.setNotices(notices);
    UUID org = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    Instant due = Instant.parse("2026-11-09T00:00:00Z");
    var policy = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.ORGANIZATION,
        false, null, null, 72, new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, due, org, due), 1, org, due);
    var exception = new CourseFunctionPolicyException(org, course, ModelFunction.TUTOR, policy, true, true,
        null, null, null);
    var organization = new FunctionAvailabilityPolicy(org, ModelFunction.TUTOR, FunctionMode.OFF,
        false, null, null, 72, null, 1, org, due);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(policies.lockNextDue(any())).thenReturn(Optional.empty());
    when(policies.find(org, ModelFunction.TUTOR)).thenReturn(Optional.of(organization));
    when(courses.lockNextDue(any())).thenReturn(Optional.of(exception)).thenReturn(Optional.empty());
    when(courses.applyPending(any())).thenReturn(exception);
    worker.applyDue();
    verify(notices).courseModeChanged(new TeacherNoticePort.CourseModeChange(org, course, ModelFunction.TUTOR,
        FunctionMode.OFF, 1, null));
  }
}
