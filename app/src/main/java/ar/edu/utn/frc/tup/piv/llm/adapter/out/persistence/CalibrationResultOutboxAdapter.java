package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationResultEventPort;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Persiste el resultado PAR-14 de una corrida en {@code llm.event_outbox}
 * dentro de la transacción del cierre de la corrida (patrón transaccional del
 * outbox): misma transacción del llamador y dedupe por {@code event_id}
 * determinista. */
@Repository
public class CalibrationResultOutboxAdapter implements CalibrationResultEventPort {

  /** Acceso JDBC a la base propia de llm-service. */
  private final JdbcTemplate jdbc;
  /** Serializador del mapa {@code dimension_deviations}. */
  private final ObjectMapper mapper;
  /** Topic Kafka de destino, configurable al desplegar. */
  private final String topic;

  /** @param jdbcParam acceso JDBC del datasource del servicio
   * @param mapperParam serializador de los desvíos por dimensión
   * @param topicParam topic de eventos de calibración */
  public CalibrationResultOutboxAdapter(JdbcTemplate jdbcParam, ObjectMapper mapperParam,
      @Value("${llm.calibration-events.topic:llm.events}") String topicParam) {
    this.jdbc = Objects.requireNonNull(jdbcParam, "jdbc es obligatorio");
    this.mapper = Objects.requireNonNull(mapperParam, "mapper es obligatorio");
    this.topic = topicParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean publish(Result event, Correlation correlation) {
    String eventType = event.passed() ? APPROVED : OUT_OF_TOLERANCE;
    return jdbc.update("""
        insert into llm.event_outbox
          (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent,
           organization_id)
        values (?, ?, ?, ?, 'tema-07-llm-service', ?,
          jsonb_build_object('calibration_run_id', ?::text, 'course_id', ?::text,
            'deviation_metric', ?::numeric, 'dimension_deviations', ?::jsonb, 'occurred_at', ?::text),
          ?, ?, %s)
        on conflict (event_id) do nothing
        """.formatted(EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL),
        event.eventId(), topic, event.courseId().toString(), eventType,
        Timestamp.from(event.occurredAt().toInstant()),
        event.calibrationRunId().toString(), event.courseId().toString(),
        event.deviationMetric(), dimensionsJson(event.dimensionDeviations()),
        event.occurredAt().toString(), correlation.requestId(), correlation.traceparent(),
        event.courseId()) == 1;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean publishFailure(Failure event, Correlation correlation) {
    return jdbc.update("""
        insert into llm.event_outbox
          (event_id, topic, message_key, event_type, producer, occurred_at, payload, request_id, traceparent,
           organization_id)
        values (?, ?, ?, ?, 'tema-07-llm-service', ?,
          jsonb_build_object('calibration_run_id', ?::text, 'course_id', ?::text, 'reason', ?::text,
            'failed_at', ?::text),
          ?, ?, %s)
        on conflict (event_id) do nothing
        """.formatted(EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL),
        event.eventId(), topic, event.courseId().toString(), RUN_FAILED,
        Timestamp.from(event.failedAt().toInstant()),
        event.runId().toString(), event.courseId().toString(), event.reason(),
        event.failedAt().toString(), correlation.requestId(), correlation.traceparent(),
        event.courseId()) == 1;
  }

  private String dimensionsJson(Map<String, BigDecimal> deviations) {
    try {
      return mapper.writeValueAsString(deviations);
    } catch (JsonProcessingException error) {
      throw new IllegalStateException("No se pudo serializar dimension_deviations", error);
    }
  }
}
