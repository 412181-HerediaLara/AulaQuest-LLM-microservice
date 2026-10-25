package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.messaging;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionExpiredEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecisionResolvedEvent;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import java.util.Optional;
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
 * {@code MODERATION_DECISION_RESOLVED} y {@code MODERATION_DECISION_EXPIRED} se publican al outbox Kafka (modo mock no
 * falla) en snake_case (regla de proyecto) y nunca con el texto del candidato.
 */
class ModerationEventPublisherTest {

    private final ApplicationEventPublisher appPublisher = mock(ApplicationEventPublisher.class);
    private final KafkaEventProducer producer = mock(KafkaEventProducer.class);

    private final ModerationDecisionRepositoryPort decisions = mock(ModerationDecisionRepositoryPort.class);

    private final ModerationEventPublisher publisher =
            new ModerationEventPublisher(appPublisher, producer, decisions);

    @Test
    void publishDecisionResolvedEnqueuesEventWithSnakeCasePayload() {
        UUID decisionId = UUID.randomUUID();
        OffsetDateTime resolvedAt = OffsetDateTime.now();
        ModerationDecisionResolvedEvent event =
                new ModerationDecisionResolvedEvent("msg-77", "BLOCK", "MEDIUM", "OFFENSIVE", decisionId, resolvedAt);

        String courseId = UUID.randomUUID().toString();
        when(decisions.findCourseIdByKey("msg-77")).thenReturn(Optional.of(courseId));
        when(producer.enqueueForCourse(any(), any(), any(), any(), any())).thenReturn(UUID.randomUUID());

        publisher.publishDecisionResolved(event);

        ArgumentCaptor<java.util.Map> payload = ArgumentCaptor.forClass(java.util.Map.class);
        // The organization of the event is the one of the decided message's course.
        verify(producer).enqueueForCourse(
                eq("llm.events"),
                eq("msg-77"),
                eq("MODERATION_DECISION_RESOLVED"),
                payload.capture(),
                eq(courseId));

        // Project rule: whatever crosses between teams is snake_case (contract section 1).
        assertThat(payload.getValue())
                .containsOnlyKeys("message_id", "decision", "severity", "category", "decision_id", "resolved_at");
        assertThat(payload.getValue().get("message_id")).isEqualTo("msg-77");
        assertThat(payload.getValue().get("decision")).isEqualTo("BLOCK");
        assertThat(payload.getValue().get("severity")).isEqualTo("MEDIUM");
        assertThat(payload.getValue().get("category")).isEqualTo("OFFENSIVE");
        assertThat(payload.getValue().get("decision_id")).isEqualTo(decisionId);
        assertThat(payload.getValue().get("resolved_at")).isEqualTo(resolvedAt.toString());
        assertThat(payload.getValue()).doesNotContainKey("candidate");
        assertThat(payload.getValue()).doesNotContainKey("text");
    }

    /** An ALLOW keeps the key with a null value: the contract says category is null with ALLOW. */
    @Test
    void publishDecisionResolvedAllowCarriesANullCategory() {
        publisher.publishDecisionResolved(
                new ModerationDecisionResolvedEvent("msg-1", "ALLOW", "LOW", null, UUID.randomUUID(), null));

        ArgumentCaptor<java.util.Map> payload = ArgumentCaptor.forClass(java.util.Map.class);
        verify(producer).enqueueForCourse(any(), any(), eq("MODERATION_DECISION_RESOLVED"), payload.capture(), any());
        assertThat(payload.getValue()).containsKey("category");
        assertThat(payload.getValue().get("category")).isNull();
    }

    @Test
    void publishDecisionExpiredEnqueuesEventWithSnakeCasePayload() {
        UUID decisionId = UUID.randomUUID();
        OffsetDateTime expiredAt = OffsetDateTime.now();

        publisher.publishDecisionExpired(new ModerationDecisionExpiredEvent("msg-9", decisionId, expiredAt));

        ArgumentCaptor<java.util.Map> payload = ArgumentCaptor.forClass(java.util.Map.class);
        // A decision without a course is published without organization.
        verify(producer).enqueueForCourse(
                eq("llm.events"),
                eq("msg-9"),
                eq("MODERATION_DECISION_EXPIRED"),
                payload.capture(),
                eq(null));
        assertThat(payload.getValue()).containsOnlyKeys("message_id", "decision_id", "expired_at");
        assertThat(payload.getValue().get("message_id")).isEqualTo("msg-9");
        assertThat(payload.getValue().get("decision_id")).isEqualTo(decisionId);
        assertThat(payload.getValue().get("expired_at")).isEqualTo(expiredAt.toString());
    }
}
