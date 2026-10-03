package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El worker vence la cola con el TTL configurado. */
class ModerationRemoderationExpiryWorkerTest {

    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);

    @Test
    void expiresWithTheConfiguredTtl() {
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(2);

        new ModerationRemoderationExpiryWorker(queue, Duration.ofHours(24)).expire();

        verify(queue).expireOlderThan(Duration.ofHours(24));
    }

    @Test
    void doesNothingSpecialWhenNothingExpired() {
        when(queue.expireOlderThan(Duration.ofHours(1))).thenReturn(0);

        new ModerationRemoderationExpiryWorker(queue, Duration.ofHours(1)).expire();

        verify(queue).expireOlderThan(Duration.ofHours(1));
    }
}
