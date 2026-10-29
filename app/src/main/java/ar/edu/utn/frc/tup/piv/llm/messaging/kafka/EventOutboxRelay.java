package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Relay asíncrono del outbox (CA1 de LLM-EP01-H07): hace polling de eventos
 * pendientes y los publica a Kafka con {@code traceparent}/{@code
 * X-Request-Id} como headers del mensaje (nunca en el body, {@code
 * .skill-hub/request-correlation-across-http-and-kafka.md}). <p>Deshabilitado
 * por defecto ({@code llm.kafka.enabled=false}) porque todavía no hay un
 * broker operado por la cátedra para S1 — activar. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class EventOutboxRelay {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(EventOutboxRelay.class);
  /** Cantidad máxima de eventos pendientes publicados en cada ciclo. */
  private static final int BATCH_SIZE = 50;

  /** Fuente de eventos pendientes y destino de las marcas. */
  private final EventOutboxRepository outboxRepository;
  /** Cliente Kafka usado para publicar los eventos. */
  private final KafkaTemplate<String, String> kafkaTemplate;
  /** Usado para serializar el envelope del evento a JSON. */
  private final ObjectMapper mapper;
  /** Días que se retienen las filas publicadas antes de purgarlas. */
  private final int outboxRetentionDays;

  /** @param outboxRepositoryParam repositorio de eventos por publicar
   * @param kafkaTemplateParam cliente Kafka a usar para publicar
   * @param mapperParam serializador JSON del envelope
   * @param retentionDaysParam días que se conservan las filas publicadas */
  public EventOutboxRelay(
      EventOutboxRepository outboxRepositoryParam,
      KafkaTemplate<String, String> kafkaTemplateParam,
      ObjectMapper mapperParam,
      @Value("${llm.kafka.outbox-retention-days:30}") int retentionDaysParam) {
    this.outboxRepository = outboxRepositoryParam;
    this.kafkaTemplate = kafkaTemplateParam;
    this.mapper = mapperParam;
    this.outboxRetentionDays = retentionDaysParam;
  }

  /** Toma hasta {@link #BATCH_SIZE} eventos pendientes del outbox y los publica
   * en Kafka. Una fila con payload JSON inválido se descarta del poll
   * (CA3 de #367) y no detiene el procesamiento de las filas siguientes. */
  @Scheduled(fixedDelayString = "${llm.kafka.outbox-poll-ms:2000}")
  public void publishPending() {
    List<EventOutboxRepository.OutboxRow> pending = outboxRepository.findUnpublished(BATCH_SIZE);
    for (EventOutboxRepository.OutboxRow row : pending) {
      try {
        publishOne(row);
      } catch (CorruptPayloadException corrupt) {
        outboxRepository.markCorrupt(row.eventId());
        LOG.warn(
            "Fila del outbox con payload inválido [eventId={}], se descarta del poll",
            row.eventId(),
            corrupt);
      } catch (IllegalStateException sendFailure) {
        outboxRepository.recordAttemptFailure(row.eventId());
        LOG.warn(
            "El envío del evento falló de forma síncrona [eventId={}], reintentará en el próximo"
                + " poll",
            row.eventId(),
            sendFailure);
      }
    }
  }

  /** Elimina filas publicadas más antiguas que {@link #outboxRetentionDays} días. */
  @Scheduled(fixedDelayString = "${llm.kafka.outbox-purge-delay-ms:86400000}")
  public void purgePublished() {
    int deleted = outboxRepository.purgePublished(outboxRetentionDays);
    if (deleted > 0) {
      LOG.info(
          "Purga del outbox: {} filas eliminadas (retención {} días)", deleted, outboxRetentionDays);
    }
  }

  /** Avisa de las filas que salieron del poll sin publicarse (payload corrupto o
   * con 10 o más fallos previos al tope del contador): nada las reintenta ni
   * las purga, así que sin este aviso quedarían olvidadas. */
  @Scheduled(fixedDelayString = "${llm.kafka.outbox-stuck-report-delay-ms:3600000}")
  public void reportStuckRows() {
    int stuck = outboxRepository.countStuck();
    if (stuck > 0) {
      LOG.warn(
          "Outbox: {} filas sin publicar fuera del poll (attempts >= {}); revisar el payload o"
              + " reponer attempts a 0 si el destino ya se recuperó",
          stuck,
          EventOutboxRepository.MAX_PUBLISH_ATTEMPTS);
    }
  }

  private void publishOne(EventOutboxRepository.OutboxRow row) {
    if (row.organizationId() == null) {
      outboxRepository.deadLetterMissingOrganization(
          row.topic(), row.messageKey(), envelopeJson(row, mapper));
      outboxRepository.markDeadLettered(row.eventId());
      LOG.warn(
          "Evento sin organization_id movido a dead-letter [eventId={}, topic={}]",
          row.eventId(), row.topic());
      return;
    }
    MessageBuilder<String> builder =
        MessageBuilder.withPayload(envelopeJson(row, mapper))
            .setHeader(KafkaHeaders.TOPIC, row.topic())
            .setHeader(KafkaHeaders.KEY, row.messageKey())
            .setHeader("eventId", row.eventId().toString())
            .setHeader("eventType", row.eventType())
            .setHeader(IdentityHeaders.TRACEPARENT, traceparent(row))
            .setHeader(IdentityHeaders.REQUEST_ID, requestId(row));
    builder.setHeader(EventEnvelope.ORGANIZATION_FIELD, row.organizationId().toString());
    Message<String> message = builder.build();

    CompletableFuture<?> future = kafkaTemplate.send(message);
    future.whenComplete(
        (result, exception) -> {
          if (exception == null) {
            outboxRepository.markPublished(row.eventId());
            LOG.info(
                "Evento publicado [eventId={}, topic={}, eventType={}]",
                row.eventId(),
                row.topic(),
                row.eventType());
          } else {
            outboxRepository.recordAttemptFailure(row.eventId());
            LOG.warn(
                "No se pudo publicar el evento [eventId={}, topic={}], reintentará en el próximo"
                    + " poll",
                row.eventId(),
                row.topic(),
                exception);
          }
        });
  }

  /** Los dos headers son obligatorios en el contrato: una fila encolada antes de
   * que el productor garantizara un traceparent W3C (guardaba solo el trace-id)
   * sale con uno raíz nuevo en vez de uno inválido o vacío.
   * @param row fila del outbox
   * @return el traceparent a publicar */
  static String traceparent(EventOutboxRepository.OutboxRow row) {
    String stored = row.correlation().traceparent();
    return TraceContext.isValidTraceparent(stored) ? stored : TraceContext.newRoot();
  }

  /** @param row fila del outbox
   * @return el X-Request-Id guardado o el eventId si falta o es inválido;
   *     estable entre reintentos de publicación */
  static String requestId(EventOutboxRepository.OutboxRow row) {
    String stored = row.correlation().requestId();
    return TraceContext.isValidRequestId(stored) ? stored : row.eventId().toString();
  }

  /** El cuerpo es el sobre de contratos-kafka §2 (organization_id obligatorio).
   * @param row fila del outbox con los datos del evento
   * @param mapper serializador JSON a usar
   * @return el envelope del evento serializado como JSON
   * @throws CorruptPayloadException si el payload guardado no es JSON válido */
  static String envelopeJson(EventOutboxRepository.OutboxRow row, ObjectMapper mapper) {
    try {
      ObjectNode envelope = mapper.createObjectNode();
      envelope.put("event_id", row.eventId().toString());
      envelope.put("event_type", row.eventType());
      envelope.put("event_version", EventEnvelope.CURRENT_VERSION);
      envelope.put("timestamp", row.occurredAt().toInstant().toString());
      envelope.put("producer", row.producer());
      envelope.set("payload", mapper.readTree(row.payloadJson()));
      if (row.organizationId() != null) {
        envelope.put(EventEnvelope.ORGANIZATION_FIELD, row.organizationId().toString());
      }
      return mapper.writeValueAsString(envelope);
    } catch (JsonProcessingException invalid) {
      throw new CorruptPayloadException(
          "El payload del evento " + row.eventId() + " no es JSON válido", invalid);
    }
  }
}
