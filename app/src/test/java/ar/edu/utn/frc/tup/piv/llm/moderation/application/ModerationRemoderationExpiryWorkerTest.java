package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El worker vence la cola con el TTL configurado y lo cuenta en la métrica de FAILED. */
class ModerationRemoderationExpiryWorkerTest {

    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Test
    void expiresWithTheConfiguredTtl() {
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(2);

        new ModerationRemoderationExpiryWorker(queue, Duration.ofHours(24), meters).expire();

        verify(queue).expireOlderThan(Duration.ofHours(24));
    }

    /** Must fail if the expiry does not count: the FAILED alert would never see a TTL expiry. */
    @Test
    void expiredJobsCountInTheSameFailedMetricAsTheWorker() {
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(3);

        new ModerationRemoderationExpiryWorker(queue, Duration.ofHours(24), meters).expire();

        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isEqualTo(3.0);
    }

    @Test
    void doesNothingSpecialWhenNothingExpired() {
        when(queue.expireOlderThan(Duration.ofHours(1))).thenReturn(0);

        new ModerationRemoderationExpiryWorker(queue, Duration.ofHours(1), meters).expire();

        verify(queue).expireOlderThan(Duration.ofHours(1));
        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isZero();
    }
}
