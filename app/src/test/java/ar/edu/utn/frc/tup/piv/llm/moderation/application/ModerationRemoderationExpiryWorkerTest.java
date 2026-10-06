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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El worker vence la cola con el TTL configurado, lo cuenta en la métrica de FAILED y avisa a chat con EXPIRED. */
class ModerationRemoderationExpiryWorkerTest {

    private final ModerationRemoderationQueuePort queue = mock(ModerationRemoderationQueuePort.class);
    private final ModerationDecisionRepositoryPort decisions = mock(ModerationDecisionRepositoryPort.class);
    private final ModerationEventPublisherPort publisher = mock(ModerationEventPublisherPort.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private ModerationRemoderationExpiryWorker worker(Duration ttl) {
        return new ModerationRemoderationExpiryWorker(
                new ModerationRemoderationWorker.Storage(queue, decisions, TransactionOperations.withoutTransaction()),
                publisher, ttl, meters);
    }

    @Test
    void expiresWithTheConfiguredTtl() {
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(List.of("a", "b"));

        worker(Duration.ofHours(24)).expire();

        verify(queue).expireOlderThan(Duration.ofHours(24));
    }

    /** Must fail if the expiry does not count: the FAILED alert would never see a TTL expiry. */
    @Test
    void expiredJobsCountInTheSameFailedMetricAsTheWorker() {
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(List.of("a", "b", "c"));

        worker(Duration.ofHours(24)).expire();

        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isEqualTo(3.0);
    }

    @Test
    void doesNothingSpecialWhenNothingExpired() {
        when(queue.expireOlderThan(Duration.ofHours(1))).thenReturn(List.of());

        worker(Duration.ofHours(1)).expire();

        verify(queue).expireOlderThan(Duration.ofHours(1));
        verify(publisher, never()).publishDecisionExpired(any());
        assertThat(meters.get("llm.moderation.queue.failed").counter().count()).isZero();
    }

    /** Must fail if a TTL expiry stays silent: chat would keep the message held for good. */
    @Test
    void tellsChatAboutEachExpiredPendingMessage() {
        ModerationDecision pending = ModerationDecision.pending("a", "ENGINE_UNAVAILABLE", "none", 5L, "h");
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(List.of("a"));
        when(decisions.findLatestByKey("a")).thenReturn(Optional.of(pending));

        worker(Duration.ofHours(24)).expire();

        ArgumentCaptor<ModerationDecisionExpiredEvent> event = ArgumentCaptor.forClass(ModerationDecisionExpiredEvent.class);
        verify(publisher).publishDecisionExpired(event.capture());
        assertThat(event.getValue().messageId()).isEqualTo("a");
        assertThat(event.getValue().decisionId()).isEqualTo(pending.getIncidentId());
    }

    @Test
    void doesNotTellChatWhenTheMessageAlreadyHasAVerdict() {
        when(queue.expireOlderThan(Duration.ofHours(24))).thenReturn(List.of("a"));
        when(decisions.findLatestByKey("a")).thenReturn(Optional.of(
                ModerationDecision.verdict("a", "omni", 10L, "h", new ModerationDecision.Outcome(ModerationSeverity.MEDIA, null))));

        worker(Duration.ofHours(24)).expire();

        verify(publisher, never()).publishDecisionExpired(any());
    }
}
