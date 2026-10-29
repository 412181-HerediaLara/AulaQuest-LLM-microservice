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
 * @param organizationId dueña del curso del agregado; null si es de plataforma */
public record EventEnvelope(
    UUID eventId, String eventType, OffsetDateTime timestamp, String producer, Object payload,
    @JsonProperty(EventEnvelope.ORGANIZATION_FIELD) @JsonInclude(JsonInclude.Include.NON_NULL)
    UUID organizationId) {

  /** {@code eventVersion} (contratos-kafka §2): la plataforma acepta solo 1.
   * Al subirla hay que persistirla por evento en el outbox, que hoy no tiene
   * columna. */
  public static final int CURRENT_VERSION = 1;

  /** Campo opcional del sobre y header Kafka con la organización del evento
   * (contratos-kafka §2): va después de {@code payload} y se omite si es nulo. */
  public static final String ORGANIZATION_FIELD = "organization_id";

  /** Evento de plataforma, sin organización.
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
