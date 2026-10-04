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

/** El worker vence la cola con el TTL, cierra cada vencido fail-closed y lo cuenta en la métrica de FAILED. */
class ModerationRemoderationExpiryWorkerTest {

    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final ModerationFailClosedResolver failClosed = mock(ModerationFailClosedResolver.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private ModerationRemoderationExpiryWorker worker(Duration ttl) {
        return new ModerationRemoderationExpiryWorker(
                queue, ttl, meters, failClosed, TransactionOperations.withoutTransaction());
    }

    private static RemoderationWorkItem expired(long id) {
        return new RemoderationWorkItem(id, "msg-" + id, new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "", List.of(), 1);
    }

    @Test
    void expiresWithTheConfiguredTtl() {
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(List.of(expired(1), expired(2)));

        worker(Duration.ofHours(24)).expire();

        verify(queue).expireOlderThan(Duration.ofHours(24));
    }

    /** Must fail if an expired job is only marked FAILED: chat would keep the message held forever. */
    @Test
    void everyExpiredJobIsClosedWithTheDefaultBlock() {
        RemoderationWorkItem first = expired(1);
        RemoderationWorkItem second = expired(2);
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(List.of(first, second));

        worker(Duration.ofHours(24)).expire();

        verify(failClosed).resolve(first);
        verify(failClosed).resolve(second);
    }

    /** Must fail if the expiry does not count: the FAILED alert would never see a TTL expiry. */
    @Test
    void expiredJobsCountInTheSameFailedMetricAsTheWorker() {
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(List.of(expired(1), expired(2), expired(3)));

        worker(Duration.ofHours(24)).expire();

        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isEqualTo(3.0);
    }

    @Test
    void doesNothingSpecialWhenNothingExpired() {
        when(queue.expireOlderThan(Duration.ofHours(1))).thenReturn(List.of());

        worker(Duration.ofHours(1)).expire();

        verify(queue).expireOlderThan(Duration.ofHours(1));
        verify(failClosed, never()).resolve(any());
        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isZero();
    }
}
