package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationActivationEventPort;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persiste los hechos de activación/suspensión de calibración en el outbox
 * durable {@code llm.event_outbox}, dentro de la transacción del cambio de estado
 * (patrón transaccional de {@code NotificationOutboxAdapter}). */
@Repository
public class CalibrationActivationOutboxAdapter implements CalibrationActivationEventPort {
  /** Base de datos propia de llm-service. */
  private final JdbcTemplate jdbc;
  /** Topic propuesto por el contrato, asignable en el despliegue. */
  private final String topic;

  /** @param jdbcParam acceso a la base propia del servicio
   * @param topicParam topic de eventos de calibración */
  public CalibrationActivationOutboxAdapter(JdbcTemplate jdbcParam,
      @Value("${llm.calibration-events.topic:llm.events}") String topicParam) {
    this.jdbc = jdbcParam;
    this.topic = topicParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean activated(Activation event, Correlation correlation) {
    return jdbc.update("""
        insert into llm.event_outbox
          (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent,
           organization_id)
        values (?, ?, ?, 'CALIBRATION_ACTIVATED', 'tema-07-llm-service', ?,
          jsonb_build_object('activation_id', ?::text, 'course_id', ?::text, 'scope', ?::text,
            'calibration_run_id', ?::text, 'challenge_id', ?::text, 'occurred_at', ?::text), ?, ?,
          %s)
        on conflict (event_id) do nothing
        """.formatted(EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL),
        event.eventId(), topic, event.courseId().toString(),
        Timestamp.from(event.occurredAt().toInstant()),
        event.activationId().toString(), event.courseId().toString(), event.scope(),
        event.calibrationRunId().toString(),
        event.challengeId() == null ? null : event.challengeId().toString(),
        event.occurredAt().toString(), correlation.requestId(), correlation.traceparent(),
        event.courseId()) == 1;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean suspended(Suspension event, Correlation correlation) {
    return jdbc.update("""
        insert into llm.event_outbox
          (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent,
           organization_id)
        values (?, ?, ?, 'CALIBRATION_SUSPENDED', 'tema-07-llm-service', ?,
          jsonb_build_object('activation_id', ?::text, 'course_id', ?::text, 'scope', ?::text,
            'challenge_id', ?::text, 'reason_code', ?::text, 'occurred_at', ?::text), ?, ?,
          %s)
        on conflict (event_id) do nothing
        """.formatted(EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL),
        event.eventId(), topic, event.courseId().toString(),
        Timestamp.from(event.occurredAt().toInstant()),
        event.activationId().toString(), event.courseId().toString(), event.scope(),
        event.challengeId() == null ? null : event.challengeId().toString(),
        event.reasonCode(), event.occurredAt().toString(), correlation.requestId(),
        correlation.traceparent(), event.courseId()) == 1;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean recalibrationRequired(RecalibrationRequired event, Correlation correlation) {
    // De plataforma (scope PLATFORM): sin organization_id.
    return jdbc.update("""
        insert into llm.event_outbox
          (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent)
        values (?, ?, ?, 'CALIBRATION_RECALIBRATION_REQUIRED', 'llm-service', ?,
          jsonb_build_object('calibrationRunId', ?::text, 'scope', ?::text,
            'reasonCode', ?::text, 'occurredAt', ?::text), ?, ?)
        on conflict (event_id) do nothing
        """,
        recalibrationEventId(event.calibrationRunId(), event.reasonCode()),
        topic, event.calibrationRunId().toString(),
        Timestamp.from(event.occurredAt().toInstant()),
        event.calibrationRunId().toString(), event.scope(),
        event.reasonCode(), event.occurredAt().toString(),
        correlation.requestId(), correlation.traceparent()) == 1;
  }

  /** Identidad determinista del hecho de recalibración: misma corrida y motivo
   * producen el mismo id, de modo que el reintento del barrido colisione en el
   * outbox ({@code on conflict (event_id) do nothing}).
   * @param runId corrida que requiere recalibración
   * @param reason motivo de expiración
   * @return UUID estable derivado de la identidad de negocio del hecho */
  private static UUID recalibrationEventId(UUID runId, String reason) {
    return UUID.nameUUIDFromBytes(
        ("llm.calibration-event.v1/CALIBRATION_RECALIBRATION_REQUIRED/" + runId + "/" + reason)
            .getBytes(StandardCharsets.UTF_8));
  }
}
