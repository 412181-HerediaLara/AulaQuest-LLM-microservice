package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import org.springframework.stereotype.Component;

/** Dedupe, ownership check and organization scope an inbound event passes first.
 * @param consumedEvents consumer-side deduplication
 * @param ownership confirms the course under the envelope organization
 * @param organizationScope thread scope installed while the event is processed */
@Component
public record InboundEventGate(
    KafkaConsumedEventsRepository consumedEvents,
    EventCourseOwnership ownership,
    OrganizationScopeContext organizationScope) {
}
