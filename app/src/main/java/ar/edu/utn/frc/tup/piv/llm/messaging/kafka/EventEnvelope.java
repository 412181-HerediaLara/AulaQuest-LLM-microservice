package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

/** @param eventId identificador único del evento
 * @param eventType tipo/nombre del evento, según el estándar de plataforma
 * @param timestamp momento en que ocurrió el evento
 * @param producer nombre del microservicio productor
 * @param payload cuerpo del evento, que viaja serializado como JSON
 * @param organizationId organization owning the aggregate; null events are rejected to dead-letter */
public record EventEnvelope(
    UUID eventId, String eventType, OffsetDateTime timestamp, String producer, Object payload,
    @JsonProperty(EventEnvelope.ORGANIZATION_FIELD) @JsonInclude(JsonInclude.Include.NON_NULL)
    UUID organizationId) {

  /** {@code eventVersion} (contratos-kafka §2): la plataforma acepta solo 1.
   * Al subirla hay que persistirla por evento en el outbox, que hoy no tiene
   * columna. */
  public static final int CURRENT_VERSION = 1;

  /** Campo y header del sobre de contrato Kafka para la organización del evento. */
  public static final String ORGANIZATION_FIELD = "organization_id";

  /** Event without organization; producers route it to dead-letter.
   * @param eventIdParam identificador único del evento
   * @param eventTypeParam tipo/nombre del evento
   * @param timestampParam momento en que ocurrió el evento
   * @param producerParam nombre del microservicio productor
   * @param payloadParam cuerpo del evento */
  public EventEnvelope(UUID eventIdParam, String eventTypeParam, OffsetDateTime timestampParam,
      String producerParam, Object payloadParam) {
    this(eventIdParam, eventTypeParam, timestampParam, producerParam, payloadParam, null);
  }
}
