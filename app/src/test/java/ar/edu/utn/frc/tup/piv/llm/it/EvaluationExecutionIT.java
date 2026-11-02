package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationExecution;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** PostgreSQL real: propiedad del claim y atomicidad de resultado/outbox sin transacción durante IA. */
class EvaluationExecutionIT extends AbstractIntegrationIT {
  @Autowired private EvaluationExecution execution;
  @Autowired private DeferredEvaluationPort deferred;
  @Autowired private KafkaEventProducer events;
  @Autowired private PlatformTransactionManager manager;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext organizationScope;
  private final List<UUID> attempts = new ArrayList<>();

  @AfterEach
  void cleanOwnClaims() {
    for (UUID attempt : attempts) {
      jdbc.update("delete from llm.event_outbox where message_key = ?", attempt.toString());
      jdbc.update("delete from llm.deferred_evaluations where attempt_id = ?", attempt);
    }
  }

  @Test
  void aCommittedResultReplaysWithoutExecutingTheBodyAgain() {
    ClosedAttempt attempt = attempt();
    assertThat(execution.initial(attempt, () -> {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
      complete(attempt);
      return EvaluationOutcome.NOT_EVALUATED;
    }, () -> { throw new AssertionError("unexpected deferral"); })).isEqualTo(EvaluationOutcome.NOT_EVALUATED);

    assertThat(execution.initial(attempt, () -> { throw new AssertionError("duplicate inference"); }, () -> { }))
        .isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(eventCount(attempt)).isEqualTo(1);
  }

  @Test
  void aNewOwnerFencesTheOldWorkersWritesAndUnexpectedDeferral() {
    ClosedAttempt attempt = attempt();
    AtomicBoolean deferredByOld = new AtomicBoolean();
    assertThatThrownBy(() -> execution.initial(attempt, () -> {
      jdbc.update("update llm.deferred_evaluations set lease_id = gen_random_uuid() where attempt_id = ?", attempt.attemptId());
      complete(attempt);
      return EvaluationOutcome.COMPLETED;
    }, () -> deferredByOld.set(true))).isInstanceOf(EvaluationExecution.LostClaim.class);
    assertThat(deferredByOld).isFalse();
    assertThat(eventCount(attempt)).isZero();
  }

  @Test
  void anExpiredLeaseCannotPublishEvenIfNoOtherWorkerHasClaimedItYet() {
    ClosedAttempt attempt = attempt();
    assertThatThrownBy(() -> execution.initial(attempt, () -> {
      jdbc.update("update llm.deferred_evaluations set lease_until = clock_timestamp() - interval '1 second'"
          + " where attempt_id = ?", attempt.attemptId());
      complete(attempt);
      return EvaluationOutcome.COMPLETED;
    }, () -> { throw new AssertionError("stale deferral"); })).isInstanceOf(EvaluationExecution.LostClaim.class);
    assertThat(eventCount(attempt)).isZero();
  }

  @Test
  void failureInsideFinalPersistenceRollsBackTheEventAndStateTogether() {
    ClosedAttempt attempt = attempt();
    assertThat(execution.initial(attempt, () -> execution.atomic(() -> {
      deferred.markCompleted(attempt.attemptId());
      events.enqueue("llm.events", attempt.attemptId().toString(), "SCORE_NOT_EVALUATED", Map.of("reason", "NO_CHAT"));
      throw new IllegalStateException("synthetic final persistence failure");
    }), () -> {
      assertThat(jdbc.queryForObject("select state from llm.deferred_evaluations where attempt_id = ?",
          String.class, attempt.attemptId())).isEqualTo("RUNNING");
      assertThat(eventCount(attempt)).isZero();
      jdbc.update("update llm.deferred_evaluations set state = 'DEFERRED' where attempt_id = ?", attempt.attemptId());
    })).isEqualTo(EvaluationOutcome.DEFERRED);
  }

  @Test
  void aConcurrentInitialDeliveryDoesNotRunASecondInference() throws Exception {
    ClosedAttempt attempt = attempt();
    var entered = new CountDownLatch(1);
    var finish = new CountDownLatch(1);
    try (var pool = Executors.newSingleThreadExecutor()) {
      // El hilo del worker no hereda la organización del hilo del test: la fija como lo haría su listener.
      var first = pool.submit(() -> { try (var ignored = organizationScope.bindOrganization(TestOrganization.ID)) { return execution.initial(attempt, () -> {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        entered.countDown();
        try {
          assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException(failure);
        }
        complete(attempt);
        return EvaluationOutcome.NOT_EVALUATED;
      }, () -> { throw new AssertionError("unexpected deferral"); }); } });
      try {
        assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(execution.initial(attempt, () -> { throw new AssertionError("duplicate inference"); }, () -> { }))
            .isEqualTo(EvaluationOutcome.DEFERRED);
      } finally {
        finish.countDown();
      }
      assertThat(first.get(15, TimeUnit.SECONDS)).isEqualTo(EvaluationOutcome.NOT_EVALUATED);
    }
    assertThat(eventCount(attempt)).isEqualTo(1);
  }

  @Test
  void anOuterTransactionIsRejectedRatherThanSuspendedWithItsLocks() {
    assertThatThrownBy(() -> new TransactionTemplate(manager).execute(status -> execution.initial(
        attempt(), () -> { throw new AssertionError("must not invoke"); }, () -> { })))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> execution.atomic(() -> null)).isInstanceOf(EvaluationExecution.LostClaim.class);
  }

  private void complete(ClosedAttempt attempt) {
    execution.atomic(() -> {
      deferred.markCompleted(attempt.attemptId());
      events.enqueue("llm.events", attempt.attemptId().toString(), "SCORE_NOT_EVALUATED", Map.of("reason", "NO_CHAT"));
      return null;
    });
  }

  private int eventCount(ClosedAttempt attempt) {
    return jdbc.queryForObject("select count(*) from llm.event_outbox where message_key = ?",
        Integer.class, attempt.attemptId().toString());
  }

  private ClosedAttempt attempt() {
    UUID id = UUID.randomUUID();
    attempts.add(id);
    var transcript = json.createArrayNode();
    transcript.addObject().put("role", "student").put("content", "consulta");
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return new ClosedAttempt(id, course, UUID.randomUUID(), UUID.randomUUID(), transcript);
  }
}
