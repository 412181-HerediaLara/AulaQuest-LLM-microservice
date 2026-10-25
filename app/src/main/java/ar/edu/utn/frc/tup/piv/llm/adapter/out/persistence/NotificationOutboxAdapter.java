package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Atomically stores notification requests in the existing durable outbox. */
@Repository
public class NotificationOutboxAdapter implements NotificationPort {
  /** Database owned by llm-service. */
  private final JdbcTemplate jdbc;
  /** Topic assigned by the platform, configurable at deployment. */
  private final String topic;

  /** @param jdbcParam database access
   * @param topicParam platform notification topic
   */
  public NotificationOutboxAdapter(JdbcTemplate jdbcParam,
      @Value("${llm.notifications.topic:notification-events}") String topicParam) {
    this.jdbc = jdbcParam;
    this.topic = topicParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean request(NotificationRequest request, Correlation correlation) {
    return jdbc.update("""
        insert into llm.event_outbox
          (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent,
           organization_id)
        values (?, ?, ?, 'NOTIFICATION_REQUESTED', 'llm-service', now(),
          jsonb_build_object('notificationRequestId', ?::text, 'sourceEventId', ?::text,
            'notificationKind', ?::text, 'courseCohortId', ?::text, 'recipientId', ?::text,
            'recipientRole', ?::text, 'subjectId', ?::text), ?, ?,
          %s)
        on conflict (event_id) do nothing
        """.formatted(EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL),
        request.notificationRequestId(), topic, request.courseCohortId().toString(),
        request.notificationRequestId().toString(), request.sourceEventId().toString(),
        request.kind().name(), request.courseCohortId().toString(), request.recipientId().toString(),
        request.role().name(), request.subjectId().toString(), correlation.requestId(),
        correlation.traceparent(), request.courseCohortId()) == 1;
  }
}
