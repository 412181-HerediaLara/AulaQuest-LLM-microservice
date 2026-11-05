package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationResultPort;
import ar.edu.utn.frc.tup.piv.llm.domain.verification.VerificationResult;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persiste el resultado de una verificación en llm.event_outbox con el patrón
 * transaccional del outbox: misma transacción del llamador y dedupe por
 * event_id determinista. */
@Repository
public class VerificationResultOutboxAdapter implements VerificationResultPort {

  /** Topic de dominio por defecto: {@code llm.events}, donde publica llm-service
   * (KAFKA_EVENT_STANDARD: {@code evaluation-events} migró a {@code llm.events}). */
  private static final String DEFAULT_TOPIC = KafkaTopics.LLM_EVENTS;

  /** Acceso JDBC a la base propia de llm-service. */
  private final JdbcTemplate jdbc;

  /** Topic Kafka de destino, configurable al desplegar. */
  private final String topic;

  /** @param jdbcParam acceso JDBC del datasource del servicio
   * @param topicParam topic de dominio para el hecho de verificación */
  public VerificationResultOutboxAdapter(JdbcTemplate jdbcParam,
      @Value("${llm.verifications.topic:" + DEFAULT_TOPIC + "}") String topicParam) {
    this.jdbc = jdbcParam;
    this.topic = topicParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean publish(VerificationResult result, NotificationPort.Correlation correlation) {
    return jdbc.update("""
        insert into llm.event_outbox
          (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent,
           organization_id)
        values (?, ?, ?, 'VERIFICATION_RESULT', 'llm-service', now(),
          jsonb_build_object('verification_result_id', ?::text, 'course_cohort_id', ?::text,
            'deployment_id', ?::text, 'reason_code', ?::text, 'incident_id', ?::text), ?, ?,
          %s)
        on conflict (event_id) do nothing
        """.formatted(EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL),
        result.verificationResultId(),
        topic,
        result.courseCohortId().toString(),
        result.verificationResultId().toString(),
        result.courseCohortId().toString(),
        result.deploymentId().toString(),
        result.reasonCode(),
        result.incidentId() == null ? null : result.incidentId().toString(),
        correlation.requestId(),
        correlation.traceparent(),
        result.courseCohortId()) == 1;
  }
}
