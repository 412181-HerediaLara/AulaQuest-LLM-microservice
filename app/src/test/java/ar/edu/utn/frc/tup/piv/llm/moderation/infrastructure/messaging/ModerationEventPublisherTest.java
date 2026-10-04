package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.messaging;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * H01-05: {@code MODERATION_DECISION_RESOLVED} se publica al outbox Kafka (modo mock no falla) con
 * el payload del veredicto diferido y nunca el texto del candidato.
 */
class ModerationEventPublisherTest {

    private final ApplicationEventPublisher appPublisher = mock(ApplicationEventPublisher.class);
    private final ModerationNotificationClient notificationClient = mock(ModerationNotificationClient.class);
    private final KafkaEventProducer producer = mock(KafkaEventProducer.class);

    private final ModerationEventPublisher publisher =
            new ModerationEventPublisher(appPublisher, notificationClient, producer);

    @Test
    void publishDecisionResolvedEnqueuesEventWithPayload() {
        UUID decisionId = UUID.randomUUID();
        OffsetDateTime resolvedAt = OffsetDateTime.now();
        ModerationDecisionResolvedEvent event =
                new ModerationDecisionResolvedEvent("msg-77", "BLOCK", "MEDIA", decisionId, resolvedAt);

        when(producer.enqueue(any(), any(), any(), any())).thenReturn(UUID.randomUUID());

        publisher.publishDecisionResolved(event);

        ArgumentCaptor<java.util.Map> payload = ArgumentCaptor.forClass(java.util.Map.class);
        verify(producer).enqueue(
                eq("llm.events"),
                eq("msg-77"),
                eq("MODERATION_DECISION_RESOLVED"),
                payload.capture());

        // Async payloads are camelCase (KAFKA_EVENT_STANDARD.md, like MESSAGE_UNBLOCKED); snake_case is the sync API.
        assertThat(payload.getValue()).containsOnlyKeys("messageId", "decision", "severity", "decisionId", "resolvedAt");
        assertThat(payload.getValue().get("messageId")).isEqualTo("msg-77");
        assertThat(payload.getValue().get("decision")).isEqualTo("BLOCK");
        assertThat(payload.getValue().get("severity")).isEqualTo("MEDIA");
        assertThat(payload.getValue().get("decisionId")).isEqualTo(decisionId);
        assertThat(payload.getValue().get("resolvedAt")).isEqualTo(resolvedAt.toString());
        assertThat(payload.getValue()).doesNotContainKey("candidate");
        assertThat(payload.getValue()).doesNotContainKey("text");
    }

    @Test
    void publishDecisionResolvedDoesNotFailInMockMode() {
        ModerationDecisionResolvedEvent event = new ModerationDecisionResolvedEvent("msg-1", "ALLOW", "BAJA", UUID.randomUUID(), null);

        publisher.publishDecisionResolved(event);

        verify(producer).enqueue(any(), any(), eq("MODERATION_DECISION_RESOLVED"), any());
    }

    @Test
    void decisionResolvedEventDefaultsTimestamp() {
        ModerationDecisionResolvedEvent event = new ModerationDecisionResolvedEvent("msg-1", "BLOCK", "MEDIA", UUID.randomUUID(), null);
        assertThat(event.resolvedAt()).isNotNull();
    }

    @Test
    void decisionResolvedEventRejectsBlankMessageId() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ModerationDecisionResolvedEvent(" ", "BLOCK", "MEDIA", UUID.randomUUID(), null));
    }

    @Test
    void decisionResolvedEventRejectsBlankDecision() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ModerationDecisionResolvedEvent("msg-1", "", "MEDIA", UUID.randomUUID(), null));
    }

    @Test
    void decisionResolvedEventRequiresDecisionId() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ModerationDecisionResolvedEvent("msg-1", "BLOCK", "MEDIA", null, null));
    }
}
