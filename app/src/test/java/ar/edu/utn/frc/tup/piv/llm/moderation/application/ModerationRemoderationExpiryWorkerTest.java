package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El worker cierra los vencidos fail-closed, de a lotes, sin que uno roto frene a los demás. */
class ModerationRemoderationExpiryWorkerTest {

    private static final Duration TTL = Duration.ofHours(24);

    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final ModerationFailClosedResolver failClosed = mock(ModerationFailClosedResolver.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private ModerationRemoderationExpiryWorker worker(Duration ttl, int batch) {
        return new ModerationRemoderationExpiryWorker(
                queue, ttl, meters, failClosed, TransactionOperations.withoutTransaction(), batch);
    }

    private static RemoderationWorkItem expired(long id) {
        return new RemoderationWorkItem(id, "msg-" + id, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "", List.of(), 1);
    }

    private double failedCount() {
        return meters.get("llm.moderation.queue.failed").counter().count();
    }

    @Test
    void looksForExpiredJobsWithTheConfiguredTtlAndBatchSize() {
        when(queue.findExpired(TTL, 7)).thenReturn(List.of());

        worker(TTL, 7).expire();

        verify(queue).findExpired(TTL, 7);
    }

    /** Must fail if an expired job is only marked FAILED: chat would keep the message held forever. */
    @Test
    void everyExpiredJobIsClosedWithTheDefaultBlockAndMarkedFailed() {
        RemoderationWorkItem first = expired(1);
        RemoderationWorkItem second = expired(2);
        when(queue.findExpired(TTL, 100)).thenReturn(List.of(first, second)).thenReturn(List.of());
        when(failClosed.resolve(any())).thenReturn(true);

        worker(TTL, 100).expire();

        verify(failClosed).resolve(first);
        verify(failClosed).resolve(second);
        verify(queue).markFailed(1);
        verify(queue).markFailed(2);
        assertThat(failedCount()).isEqualTo(2.0);
    }

    /** Must fail if the metric counts a message that already had a verdict: the FAILED alert would lie. */
    @Test
    void aMessageThatWasAlreadyResolvedIsClosedDoneAndNotCounted() {
        RemoderationWorkItem resolved = expired(1);
        RemoderationWorkItem held = expired(2);
        when(queue.findExpired(TTL, 100)).thenReturn(List.of(resolved, held)).thenReturn(List.of());
        when(failClosed.resolve(resolved)).thenReturn(false);
        when(failClosed.resolve(held)).thenReturn(true);

        worker(TTL, 100).expire();

        verify(queue).markDone(1);
        verify(queue, never()).markFailed(1);
        verify(queue).markFailed(2);
        assertThat(failedCount()).isEqualTo(1.0);
    }

    /** Must fail if one broken job blocks the rest: it used to roll back the whole expiry pass. */
    @Test
    void aJobThatFailsStaysPendingAndDoesNotStopTheOthers() {
        RemoderationWorkItem broken = expired(1);
        RemoderationWorkItem fine = expired(2);
        when(queue.findExpired(TTL, 100)).thenReturn(List.of(broken, fine)).thenReturn(List.of(broken));
        when(failClosed.resolve(broken)).thenThrow(new IllegalStateException("outbox down"));
        when(failClosed.resolve(fine)).thenReturn(true);

        worker(TTL, 100).expire();

        verify(queue, never()).markFailed(1);
        verify(queue, never()).markDone(1);
        verify(queue).markFailed(2);
        assertThat(failedCount()).isEqualTo(1.0);
    }

    /** The pass keeps going while it makes progress, so a backlog bigger than one batch is fully drained. */
    @Test
    void drainsABacklogBiggerThanOneBatch() {
        when(queue.findExpired(TTL, 2))
                .thenReturn(List.of(expired(1), expired(2)))
                .thenReturn(List.of(expired(3)))
                .thenReturn(List.of());
        when(failClosed.resolve(any())).thenReturn(true);

        worker(TTL, 2).expire();

        assertThat(failedCount()).isEqualTo(3.0);
    }

    /** Must fail if the loop never ends: a batch made only of broken jobs makes no progress and stops. */
    @Test
    void stopsWhenEveryJobOfTheBatchFails() {
        when(queue.findExpired(TTL, 100)).thenReturn(List.of(expired(1)));
        when(failClosed.resolve(any())).thenThrow(new IllegalStateException("outbox down"));

        worker(TTL, 100).expire();

        verify(queue).findExpired(TTL, 100);
        assertThat(failedCount()).isZero();
    }

    @Test
    void doesNothingSpecialWhenNothingExpired() {
        when(queue.findExpired(Duration.ofHours(1), 100)).thenReturn(List.of());

        worker(Duration.ofHours(1), 100).expire();

        verify(failClosed, never()).resolve(any());
        assertThat(failedCount()).isZero();
    }
}
