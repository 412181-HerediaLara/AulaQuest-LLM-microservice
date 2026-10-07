package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionExpiredEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El evento EXPIRED sale solo si el candidato sigue PENDING: una decisión final ya resolvió al mensaje. */
class ExpiredDecisionNotifierTest {

    private final ModerationDecisionRepositoryPort decisions = mock(ModerationDecisionRepositoryPort.class);
    private final ModerationEventPublisherPort publisher = mock(ModerationEventPublisherPort.class);
    private final ExpiredDecisionNotifier notifier = new ExpiredDecisionNotifier(decisions, publisher);

    @Test
    void publishesWhenTheLatestDecisionIsStillPending() {
        ModerationDecision pending = ModerationDecision.pending("m", "ENGINE_UNAVAILABLE", "none", 5L, "h");
        when(decisions.findLatestByKey("m")).thenReturn(Optional.of(pending));

        notifier.notifyExpired("m");

        ArgumentCaptor<ModerationDecisionExpiredEvent> event = ArgumentCaptor.forClass(ModerationDecisionExpiredEvent.class);
        verify(publisher).publishDecisionExpired(event.capture());
        org.assertj.core.api.Assertions.assertThat(event.getValue().messageId()).isEqualTo("m");
        org.assertj.core.api.Assertions.assertThat(event.getValue().decisionId()).isEqualTo(pending.getIncidentId());
    }

    /** Must fail if a message that already has its verdict also gets an EXPIRED: chat would send it to review. */
    @Test
    void staysSilentWhenThereIsAFinalDecision() {
        when(decisions.findLatestByKey("m")).thenReturn(Optional.of(
                ModerationDecision.verdict("m", "omni", 10L, "h", new ModerationDecision.Outcome(ModerationSeverity.MEDIA, null))));

        notifier.notifyExpired("m");

        verify(publisher, never()).publishDecisionExpired(any());
    }

    @Test
    void staysSilentWhenThereIsNoDecision() {
        when(decisions.findLatestByKey("m")).thenReturn(Optional.empty());

        notifier.notifyExpired("m");

        verify(publisher, never()).publishDecisionExpired(any());
    }
}
