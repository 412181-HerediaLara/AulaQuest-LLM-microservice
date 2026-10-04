package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionEnum;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationEventPublisherPort;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Fail-closed: un mensaje que la re-moderación no pudo clasificar se cierra con BLOCK/MEDIA, una sola vez. */
class ModerationFailClosedResolverTest {

    private final ModerationDecisionRepositoryPort decisions = mock(ModerationDecisionRepositoryPort.class);
    private final ModerationEventPublisherPort publisher = mock(ModerationEventPublisherPort.class);
    private final ModerationFailClosedResolver resolver = new ModerationFailClosedResolver(decisions, publisher);

    private static RemoderationWorkItem item() {
        return new RemoderationWorkItem(1, "msg-1", new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "", List.of(), 5);
    }

    private static ModerationDecision pending() {
        return ModerationDecision.pending("msg-1", "ENGINE_UNAVAILABLE", "none", 5, "hash-1");
    }

    @Test
    void insertsTheDefaultBlockOverThePendingAndEmitsTheEvent() {
        when(decisions.findLatestByKey("msg-1")).thenReturn(Optional.of(pending()));
        ArgumentCaptor<ModerationDecision> stored = ArgumentCaptor.forClass(ModerationDecision.class);
        when(decisions.insertSuperseding(any(), stored.capture(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        assertThat(resolver.resolve(item())).isTrue();

        assertThat(stored.getValue().getDecision()).isEqualTo(ModerationDecisionEnum.BLOCK);
        assertThat(stored.getValue().getSeverity()).isEqualTo("MEDIA");
        assertThat(stored.getValue().getContentHash()).isEqualTo("hash-1");
        ArgumentCaptor<ModerationDecisionResolvedEvent> event = ArgumentCaptor.forClass(ModerationDecisionResolvedEvent.class);
        verify(publisher).publishDecisionResolved(event.capture());
        assertThat(event.getValue().decision()).isEqualTo("BLOCK");
        assertThat(event.getValue().decisionId()).isEqualTo(stored.getValue().getIncidentId());
    }

    /** Must fail if a message that already has a final verdict is overwritten by the default block. */
    @Test
    void doesNothingWhenTheMessageAlreadyHasAFinalDecision() {
        when(decisions.findLatestByKey("msg-1")).thenReturn(Optional.of(
                ModerationDecision.allow("msg-1", new ModerationDecision.ClassifierRun("CLEAN", "omni", 3), "h", "BAJA")));

        assertThat(resolver.resolve(item())).isFalse();

        verify(decisions, never()).insertSuperseding(any(), any(), any(), any(), any());
        verify(publisher, never()).publishDecisionResolved(any());
    }

    /** If another worker stored the final row first, ours returns theirs: no duplicate verdict. */
    @Test
    void doesNotEmitTheEventWhenAnotherWorkerWonTheRace() {
        when(decisions.findLatestByKey("msg-1")).thenReturn(Optional.of(pending()));
        when(decisions.insertSuperseding(any(), any(), any(), any(), any()))
                .thenReturn(ModerationDecision.failClosed("msg-1", "hash-1"));

        assertThat(resolver.resolve(item())).isFalse();

        verify(publisher, never()).publishDecisionResolved(any());
    }

    /** The queue text can already be gone (TTL, E-7), and there may be no PENDING row at all. */
    @Test
    void usesAnEmptyHashWhenThereIsNoPendingToCopyItFrom() {
        when(decisions.findLatestByKey("msg-1")).thenReturn(Optional.empty());
        ArgumentCaptor<ModerationDecision> stored = ArgumentCaptor.forClass(ModerationDecision.class);
        when(decisions.insertSuperseding(any(), stored.capture(), any(), any(), any()))
                .thenAnswer(inv -> inv.getArgument(1));

        resolver.resolve(item());

        assertThat(stored.getValue().getContentHash()).isEmpty();
        verify(publisher).publishDecisionResolved(any());
    }
}
