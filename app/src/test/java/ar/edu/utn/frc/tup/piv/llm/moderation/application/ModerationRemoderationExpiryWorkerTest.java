package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionExpiredEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * El worker vence la cola con el TTL configurado, lo cuenta en la métrica de FAILED y avisa a chat con EXPIRED. Cada
 * mensaje va en su propia transacción: el fallo de uno no revierte ni frena a los demás.
 */
class ModerationRemoderationExpiryWorkerTest {

    private static final Duration TTL = Duration.ofHours(24);

    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final ModerationDecisionRepositoryPort decisions = mock(ModerationDecisionRepositoryPort.class);
    private final ModerationEventPublisherPort publisher = mock(ModerationEventPublisherPort.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private ModerationRemoderationExpiryWorker worker(Duration ttl) {
        return new ModerationRemoderationExpiryWorker(
                new ModerationRemoderationWorker.Storage(queue, decisions, TransactionOperations.withoutTransaction()),
                publisher, ttl, meters);
    }

    private static ModerationDecision pending(String key) {
        return ModerationDecision.pending(key, "ENGINE_UNAVAILABLE", "none", 5L, "h");
    }

    @Test
    void expiresEachCandidateWithTheConfiguredTtl() {
        when(queue.findExpired(TTL)).thenReturn(List.of("a", "b"));
        when(queue.expire("a", TTL)).thenReturn(true);
        when(queue.expire("b", TTL)).thenReturn(true);

        worker(TTL).expire();

        verify(queue).expire("a", TTL);
        verify(queue).expire("b", TTL);
    }

    /** Must fail if the expiry does not count: the FAILED alert would never see a TTL expiry. */
    @Test
    void expiredJobsCountInTheSameFailedMetricAsTheWorker() {
        when(queue.findExpired(TTL)).thenReturn(List.of("a", "b", "c"));
        when(queue.expire(any(), any())).thenReturn(true);

        worker(TTL).expire();

        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isEqualTo(3.0);
    }

    @Test
    void doesNothingSpecialWhenNothingExpired() {
        when(queue.findExpired(Duration.ofHours(1))).thenReturn(List.of());

        worker(Duration.ofHours(1)).expire();

        verify(queue, never()).expire(any(), any());
        verify(publisher, never()).publishDecisionExpired(any());
        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isZero();
    }

    /** Another worker may have closed the job between the read and the update: no event and no count for it. */
    @Test
    void aJobThatIsNoLongerPendingIsNeitherCountedNorReported() {
        when(queue.findExpired(TTL)).thenReturn(List.of("a"));
        when(queue.expire("a", TTL)).thenReturn(false);

        worker(TTL).expire();

        verify(publisher, never()).publishDecisionExpired(any());
        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isZero();
    }

    /** Must fail if a TTL expiry stays silent: chat would keep the message held for good. */
    @Test
    void tellsChatAboutEachExpiredPendingMessage() {
        ModerationDecision pending = pending("a");
        when(queue.findExpired(TTL)).thenReturn(List.of("a"));
        when(queue.expire("a", TTL)).thenReturn(true);
        when(decisions.findLatestByKey("a")).thenReturn(Optional.of(pending));

        worker(TTL).expire();

        ArgumentCaptor<ModerationDecisionExpiredEvent> event = ArgumentCaptor.forClass(ModerationDecisionExpiredEvent.class);
        verify(publisher).publishDecisionExpired(event.capture());
        assertThat(event.getValue().messageId()).isEqualTo("a");
        assertThat(event.getValue().decisionId()).isEqualTo(pending.getIncidentId());
    }

    @Test
    void doesNotTellChatWhenTheMessageAlreadyHasAVerdict() {
        when(queue.findExpired(TTL)).thenReturn(List.of("a"));
        when(queue.expire("a", TTL)).thenReturn(true);
        when(decisions.findLatestByKey("a")).thenReturn(Optional.of(
                ModerationDecision.verdict("a", "omni", 10L, "h",
                        new ModerationDecision.Outcome(ModerationSeverity.MEDIA, null))));

        worker(TTL).expire();

        verify(publisher, never()).publishDecisionExpired(any());
    }

    /**
     * Review of PR 91: one failing notification must not take the rest of the batch with it. Here the outbox fails for
     * "b"; "a" and "c" are still expired and reported, and only they count.
     */
    @Test
    void aFailureOnOneMessageDoesNotStopTheOthers() {
        when(queue.findExpired(TTL)).thenReturn(List.of("a", "b", "c"));
        when(queue.expire(any(), any())).thenReturn(true);
        for (String key : List.of("a", "b", "c")) {
            when(decisions.findLatestByKey(key)).thenReturn(Optional.of(pending(key)));
        }
        doThrow(new IllegalStateException("outbox down")).when(publisher)
                .publishDecisionExpired(argThat(event -> event != null && "b".equals(event.messageId())));

        worker(TTL).expire();

        verify(publisher).publishDecisionExpired(argThat(event -> event != null && "a".equals(event.messageId())));
        verify(publisher).publishDecisionExpired(argThat(event -> event != null && "c".equals(event.messageId())));
        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isEqualTo(2.0);
    }

    /** The failed message is retried on the next pass: the transaction is the unit, so nothing half-done is kept. */
    @Test
    void eachMessageRunsInItsOwnTransaction() {
        java.util.concurrent.atomic.AtomicInteger transactions = new java.util.concurrent.atomic.AtomicInteger();
        TransactionOperations counting = new TransactionOperations() {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                transactions.incrementAndGet();
                return action.doInTransaction(null);
            }
        };
        when(queue.findExpired(TTL)).thenReturn(List.of("a", "b", "c"));
        when(queue.expire(any(), any())).thenReturn(true);

        new ModerationRemoderationExpiryWorker(
                new ModerationRemoderationWorker.Storage(queue, decisions, counting), publisher, TTL, meters).expire();

        assertThat(transactions.get()).isEqualTo(3);
    }
}
