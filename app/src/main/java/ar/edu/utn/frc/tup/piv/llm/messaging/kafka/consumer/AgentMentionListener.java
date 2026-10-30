package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionEventService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.MentionSource;
import ar.edu.utn.frc.tup.piv.llm.configuration.AgentMentionKafkaConfiguration;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.AgentMentionResolvedPayload;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Headers;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Menciones al agente por evento, de chat y de comunidad (2026-10-22).
 * Grupo propio: compartir el de {@link ModerationReversalListener} repartiría
 * las particiones de {@code chat.events} y cada uno perdería mensajes.
 * Deduplica por {@code event_id} y publica siempre el resultado por el
 * outbox en la misma transacción. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class AgentMentionListener {
  /** Registro de diagnóstico; nunca incluye el texto de la mención. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentMentionListener.class);
  /** Grupo consumidor propio del agente. */
  static final String CONSUMER_GROUP = "llm-service-agent-mentions";
  /** Mención desde el canal del curso. */
  static final String CHAT_MENTIONED = "CHAT_AGENT_MENTIONED";
  /** Mención desde un foro. */
  static final String COMMUNITY_MENTIONED = "COMMUNITY_AGENT_MENTIONED";
  /** Resultado que publica llm-service. */
  static final String RESOLVED = "AGENT_MENTION_RESOLVED";
  /** Productor autorizado del chat. */
  static final String CHAT_PRODUCER = "tema-11-chat";
  /** Productor autorizado de comunidad. */
  static final String COMMUNITY_PRODUCER = "tema-14-community-service";
  /** Tope del extracto de cada cita en el evento. */
  static final int EXCERPT_MAX_CHARS = AgentMentionLimits.EXCERPT_MAX_CHARS;
  /** Tope del texto de respuesta publicado en el evento. */
  static final int REPLY_TEXT_MAX_CHARS = AgentMentionLimits.REPLY_TEXT_MAX_CHARS;

  /** Resolución de la mención. */
  private final AgentMentionEventService mentions;
  /** Deduplicación del lado consumidor. */
  private final KafkaConsumedEventsRepository consumedEvents;
  /** Destino de los eventos inválidos. */
  private final DeadLetterPublisher deadLetterPublisher;
  /** Outbox de llm.events. */
  private final KafkaEventProducer events;
  /** Parser del envelope. */
  private final ObjectMapper mapper;
  /** Solo el cierre y el outbox comparten transacción; nunca la resolución de IA. */
  private final TransactionTemplate transactions;
  /** Registra la organización dueña del curso que declara el evento. */
  private final EventCourseOwnership ownership;
  /** Scope de organización instalado durante el procesamiento del evento. */
  private final OrganizationScopeContext organizationScope;

  /** @param mentionsParam resolución de la mención
   * @param gateParam deduplicación y organización dueña del curso
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param eventsParam outbox de llm.events
   * @param mapperParam parser del envelope
   * @param transactionManager transacción corta de cierre */
  public AgentMentionListener(
      AgentMentionEventService mentionsParam,
      InboundEventGate gateParam,
      DeadLetterPublisher deadLetterPublisherParam,
      KafkaEventProducer eventsParam,
      ObjectMapper mapperParam,
      PlatformTransactionManager transactionManager) {
    this.mentions = mentionsParam;
    this.consumedEvents = gateParam.consumedEvents();
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.events = eventsParam;
    this.mapper = mapperParam;
    this.transactions = new TransactionTemplate(transactionManager);
    this.ownership = gateParam.ownership();
    this.organizationScope = gateParam.organizationScope();
  }

  /** @param rawValue cuerpo crudo del mensaje Kafka
   * @param key clave del mensaje (request_id)
   * @param topic tópico de origen
   * @param headers headers con traceparent y X-Request-Id */
  @KafkaListener(topics = {KafkaTopics.CHAT_EVENTS, KafkaTopics.COMMUNITY_EVENTS}, groupId = CONSUMER_GROUP,
      containerFactory = AgentMentionKafkaConfiguration.CONTAINER_FACTORY)
  public void onMessage(
      @Payload String rawValue,
      @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) String key,
      @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
      @Headers Map<String, Object> headers) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValue);
    } catch (Exception malformed) {
      // Los dos tópicos mezclan eventos de otros productores: no es nuestro.
      LOG.warn("Mensaje ilegible en {} ignorado", topic);
      return;
    }
    String eventType = envelope.path("event_type").asText(null);
    MentionSource source = sourceOf(topic, eventType);
    if (source == null) {
      LOG.debug("Evento '{}' en {} ignorado: no es una mención del agente", eventType, topic);
      return;
    }
    String traceparent = EnvelopeValidation.textHeader(headers.get(IdentityHeaders.TRACEPARENT));
    String requestId = EnvelopeValidation.textHeader(headers.get(IdentityHeaders.REQUEST_ID));
    String organizationRejection = EnvelopeValidation.organizationRejection(envelope, headers.get(EventEnvelope.ORGANIZATION_FIELD));
    if (organizationRejection != null) {
      deadLetterPublisher.send(topic, key, rawValue, organizationRejection);
      return;
    }
    String previousRequest = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    String previousTrace = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    try {
      putCorrelation(traceparent, requestId);
      handle(new Received(topic, key, rawValue, envelope, eventType, source), traceparent, requestId);
    } finally {
      TraceContext.restoreMdc(TraceContext.REQUEST_ID_MDC_KEY, previousRequest);
      TraceContext.restoreMdc(TraceContext.TRACEPARENT_MDC_KEY, previousTrace);
    }
  }

  private void handle(Received received, String traceparent, String requestId) {
    JsonNode envelope = received.envelope();
    UUID eventId = EnvelopeValidation.eventId(envelope);
    String rejection = EnvelopeValidation.rejection(envelope, eventId, traceparent, requestId);
    String producer = received.source() == MentionSource.CHAT_EVENT ? CHAT_PRODUCER : COMMUNITY_PRODUCER;
    if (rejection == null && !producer.equals(envelope.path("producer").asText(null))) {
      rejection = received.eventType() + " de un productor distinto de " + producer;
    }
    AgentMentionEventParser.Parsed parsed = rejection == null
        ? AgentMentionEventParser.parse(envelope.path("payload"), received.source()) : null;
    if (parsed != null && parsed.rejection() != null) {
      rejection = received.eventType() + " " + parsed.rejection();
    }
    if (rejection != null) {
      deadLetterPublisher.send(received.topic(), received.key(), received.rawValue(), rejection);
      return;
    }
    if (consumedEvents.wasConsumed(eventId)) {
      LOG.info("Mención duplicada ignorada [eventId={}]", eventId);
      return;
    }
    AgentMentionService.Request request = parsed.request();
    // Sin organización válida el evento se reintenta y termina en dead-letter.
    UUID organizationId = ownership.claim(envelope, request.cohortUuid());
    try (var ignored = organizationScope.bindOrganization(organizationId)) {
      CallerIdentity actor = new CallerIdentity(producer, UUID.fromString(request.studentId()), requestId,
          traceparent);
      AgentMentionEventService.Resolution resolution = mentions.resolve(request, actor);
      transactions.executeWithoutResult(status -> {
        consumedEvents.lockAgentResolution(request.messageId());
        if (consumedEvents.tryReserve(eventId, received.topic(), received.eventType(), CONSUMER_GROUP)
            && !events.alreadyEnqueued(RESOLVED, request.messageId())) {
          events.enqueueForCourse(KafkaTopics.LLM_EVENTS, request.messageId(), RESOLVED,
              payload(request, received.source(), resolution), request.cohortUuid());
        }
      });
      LOG.info("Mención resuelta [requestId={}, status={}]", request.messageId(), resolution.status());
    }
  }

  private static AgentMentionResolvedPayload payload(
      AgentMentionService.Request request, MentionSource source, AgentMentionEventService.Resolution resolution) {
    var context = request.context();
    return new AgentMentionResolvedPayload(
        UUID.fromString(request.messageId()),
        source == MentionSource.CHAT_EVENT ? "CHAT" : "COMMUNITY",
        request.cohortUuid(),
        new AgentMentionResolvedPayload.Place(context.type(), context.id(), context.triggerMessageId()),
        resolution.status().name(),
        truncate(resolution.replyText(), REPLY_TEXT_MAX_CHARS),
        resolution.citations().stream()
            .map(c -> new AgentMentionResolvedPayload.Citation(c.documentId(), c.documentName(),
                c.pageNumber(), c.chunkIndex(), excerpt(c.excerpt()), c.pageType(), c.similarity()))
            .toList(),
        resolution.retryAfterSeconds(),
        OffsetDateTime.now(ZoneOffset.UTC),
        resolution.reasonCode());
  }

  private static String excerpt(String text) {
    return truncate(text, EXCERPT_MAX_CHARS);
  }

  private static String truncate(String text, int max) {
    if (text == null || text.codePointCount(0, text.length()) <= max) {
      return text;
    }
    return text.substring(0, text.offsetByCodePoints(0, max));
  }

  private static MentionSource sourceOf(String topic, String eventType) {
    if (KafkaTopics.CHAT_EVENTS.equals(topic) && CHAT_MENTIONED.equals(eventType)) {
      return MentionSource.CHAT_EVENT;
    }
    if (KafkaTopics.COMMUNITY_EVENTS.equals(topic) && COMMUNITY_MENTIONED.equals(eventType)) {
      return MentionSource.COMMUNITY_EVENT;
    }
    return null;
  }

  private static void putCorrelation(String traceparent, String requestId) {
    if (TraceContext.isValidRequestId(requestId)) {
      MDC.put(TraceContext.REQUEST_ID_MDC_KEY, requestId);
    }
    if (TraceContext.isValidTraceparent(traceparent)) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, traceparent);
    }
  }

  /** @param topic tópico de origen
   * @param key clave del mensaje
   * @param rawValue cuerpo crudo
   * @param envelope envelope leído
   * @param eventType tipo de evento
   * @param source por dónde llegó */
  private record Received(
      String topic, String key, String rawValue, JsonNode envelope, String eventType, MentionSource source) { }
}
