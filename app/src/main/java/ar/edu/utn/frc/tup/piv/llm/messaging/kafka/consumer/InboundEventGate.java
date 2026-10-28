package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import org.springframework.stereotype.Component;

/**
 * Dedupe and course ownership checks an inbound event passes first.
 *
 * @param consumedEvents consumer-side deduplication
 * @param ownership registers the course under the envelope organization
 */
@Component
public record InboundEventGate(
    KafkaConsumedEventsRepository consumedEvents, EventCourseOwnership ownership) {
}
