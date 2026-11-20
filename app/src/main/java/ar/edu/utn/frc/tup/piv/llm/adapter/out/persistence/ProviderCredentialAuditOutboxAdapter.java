package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderAdminFact;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAdminEventPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// Contrato PROPUESTO a Backoffice (issue 511): solo existe con
// llm.credentials.audit-events.enabled=true. El event_id sale del hecho, así
// que reemitirlo no duplica: on conflict do nothing.
/** Encola en el outbox los eventos {@code PROVIDER_CREDENTIAL_*} hacia
 * {@code llm.events}, con la credencial como clave y su organización en el
 * sobre. Exige la transacción del cambio que publica. */
@Repository
@ConditionalOnProperty(prefix = "llm.credentials.audit-events", name = "enabled", havingValue = "true")
public class ProviderCredentialAuditOutboxAdapter implements ProviderAdminEventPort {
  /** Productor del sobre. */
  static final String PRODUCER = "tema-07-llm-service";

  /** Outbox del servicio. */
  private final JdbcTemplate jdbc;
  /** Serializador del cuerpo, con los nombres en snake_case. */
  private final ObjectMapper mapper;

  /** @param jdbcParam acceso a la base de llm-service
   * @param mapperParam serializador de la aplicación */
  public ProviderCredentialAuditOutboxAdapter(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = EventOutboxRepository.snakeCasePayloadMapper(mapperParam);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean publish(ProviderAdminFact fact) {
    CallerIdentity actor = fact.actor();
    return jdbc.update("insert into llm.event_outbox (event_id, topic, message_key, event_type, producer,"
        + " occurred_at, payload, request_id, traceparent, organization_id)"
        + " values (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?) on conflict (event_id) do nothing",
        fact.eventId(), KafkaTopics.LLM_EVENTS, fact.credential().id().toString(), fact.action().eventType(),
        PRODUCER, Timestamp.from(fact.occurredAt()), json(ProviderCredentialAuditPayload.of(fact)),
        requestId(actor), traceparent(actor), fact.credential().organizationId()) == 1;
  }

  // Sin una correlación válida va nulo: el relay arma una al publicar.
  private static String requestId(CallerIdentity actor) {
    return TraceContext.isValidRequestId(actor.requestId()) ? actor.requestId() : null;
  }

  private static String traceparent(CallerIdentity actor) {
    return TraceContext.isValidTraceparent(actor.traceparent()) ? TraceContext.childOf(actor.traceparent()) : null;
  }

  private String json(ProviderCredentialAuditPayload payload) {
    try {
      return mapper.writeValueAsString(payload);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("No se pudo serializar el evento de auditoría de la credencial", failure);
    }
  }
}
