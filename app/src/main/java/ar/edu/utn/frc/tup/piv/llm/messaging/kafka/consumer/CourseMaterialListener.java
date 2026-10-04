package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIngestionService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Headers;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Consumidor idempotente de {@code courses.events} (Tema 02, HU 4477): alta,
 * actualización (Shadow Indexing) y baja lógica de material del curso. Filtra
 * por {@code eventType}, valida envelope y headers antes de reservar el
 * {@code eventId} (dedupe) y manda lo inválido a {@code event_dead_letter} sin
 * bloquear la partición. Corre en una sola transacción. */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class CourseMaterialListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseMaterialListener.class);
  /** Grupo consumidor propio (contratos-kafka v2 §9). */
  static final String CONSUMER_GROUP = "tema-07-llm-service-group";
  /** Alta de material (FILE, LINK o VIDEO). */
  static final String UPLOADED = "COURSE_MATERIAL_UPLOADED";
  /** Nueva versión de un material existente: dispara Shadow Indexing. */
  static final String UPDATED = "COURSE_MATERIAL_UPDATED";
  /** Baja lógica de un material: deja de participar de la búsqueda. */
  static final String REMOVED = "COURSE_MATERIAL_REMOVED";

  /** Encola trabajos de ingesta de material. */
  private final RagMaterialIngestionService materialIngestion;

  /** Permite la baja lógica de un material retirado. */
  private final RagDocumentRepository documents;

  /** Permite descartar los trabajos pendientes de un material retirado. */
  private final RagIngestionJobRepository ingestionJobs;

  /** Deduplicación del lado consumidor. */
  private final KafkaConsumedEventsRepository consumedEvents;

  /** Destino de los eventos mal formados o inválidos. */
  private final DeadLetterPublisher deadLetterPublisher;

  /** Usado para parsear el envelope del evento recibido. */
  private final ObjectMapper mapper;

  /** @param materialIngestionParam servicio de encolado de ingesta
   * @param documentsParam repositorio de documentos RAG
   * @param ingestionJobsParam repositorio de la cola de ingesta
   * @param consumedEventsParam repositorio de deduplicación
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param mapperParam parser del envelope */
  public CourseMaterialListener(
      RagMaterialIngestionService materialIngestionParam,
      RagDocumentRepository documentsParam,
      RagIngestionJobRepository ingestionJobsParam,
      KafkaConsumedEventsRepository consumedEventsParam,
      DeadLetterPublisher deadLetterPublisherParam,
      ObjectMapper mapperParam) {
    this.materialIngestion = materialIngestionParam;
    this.documents = documentsParam;
    this.ingestionJobs = ingestionJobsParam;
    this.consumedEvents = consumedEventsParam;
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.mapper = mapperParam;
  }

  /** @param rawValue cuerpo crudo del mensaje Kafka (el envelope serializado)
   * @param key clave del mensaje Kafka (courseCohortId)
   * @param headers headers del mensaje, con traceparent y X-Request-Id */
  @KafkaListener(topics = KafkaTopics.COURSES_EVENTS, groupId = CONSUMER_GROUP)
  @Transactional
  public void onMessage(
      @Payload String rawValue,
      @Header(value = "kafka_receivedMessageKey", required = false) String key,
      @Headers Map<String, Object> headers) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValue);
    } catch (Exception malformed) {
      deadLetterPublisher.send(
          KafkaTopics.COURSES_EVENTS, key, rawValue, "JSON malformado: " + malformed.getMessage());
      return;
    }

    String eventType = envelope.path("eventType").asText(null);
    if (!isMaterialEvent(eventType)) {
      LOG.debug("Evento de otro tipo ignorado [eventType={}]", eventType);
      return;
    }

    UUID eventId = EnvelopeValidation.eventId(envelope);
    Correlation correlation =
        new Correlation(
            EnvelopeValidation.textHeader(headers.get(IdentityHeaders.TRACEPARENT)),
            EnvelopeValidation.textHeader(headers.get(IdentityHeaders.REQUEST_ID)));
    String rejection =
        EnvelopeValidation.rejection(
            envelope, eventId, correlation.traceparent(), correlation.requestId());
    if (rejection != null) {
      deadLetterPublisher.send(KafkaTopics.COURSES_EVENTS, key, rawValue, rejection);
      return;
    }

    boolean isNew =
        consumedEvents.tryReserve(eventId, KafkaTopics.COURSES_EVENTS, eventType, CONSUMER_GROUP);
    if (!isNew) {
      LOG.info("Evento duplicado ignorado [eventId={}, eventType={}]", eventId, eventType);
      return;
    }

    JsonNode payload = envelope.path("payload");
    if (REMOVED.equals(eventType)) {
      remove(payload, key, rawValue);
    } else {
      enqueue(payload, correlation, key, rawValue);
    }
  }

  /** @param payload nodo `payload` de un alta/actualización
   * @param correlation headers de correlación del evento
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo, para dead-letter */
  private void enqueue(JsonNode payload, Correlation correlation, String key, String rawValue) {
    UUID courseCohortId = uuidOrNull(payload, "courseCohortId");
    String contentId = text(payload, "contentId");
    SourceType type = typeOrNull(payload);
    String url = type == null ? null : urlFor(type, payload);
    if (courseCohortId == null || isBlank(contentId) || type == null || isBlank(url)) {
      deadLetterPublisher.send(
          KafkaTopics.COURSES_EVENTS,
          key,
          rawValue,
          "COURSE_MATERIAL_* sin courseCohortId, contentId, type o url válidos");
      return;
    }
    int version = payload.path("version").asInt(1);
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            contentId,
            type,
            url,
            text(payload, "transcriptUrl"),
            version,
            new RagIngestionJob.Correlation(correlation.traceparent(), correlation.requestId()));
    materialIngestion
        .enqueue(courseCohortId, source)
        .ifPresentOrElse(
            enqueued ->
                LOG.info(
                    "Material encolado [contentId={}, type={}, version={}]",
                    contentId,
                    type,
                    version),
            () ->
                LOG.info(
                    "Material ya encolado, evento ignorado [contentId={}, version={}]",
                    contentId,
                    version));
  }

  /** @param payload nodo `payload` de la baja
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo, para dead-letter */
  private void remove(JsonNode payload, String key, String rawValue) {
    UUID courseCohortId = uuidOrNull(payload, "courseCohortId");
    String contentId = text(payload, "contentId");
    if (courseCohortId == null || isBlank(contentId)) {
      deadLetterPublisher.send(
          KafkaTopics.COURSES_EVENTS, key, rawValue, "COURSE_MATERIAL_REMOVED sin cohorte o contentId");
      return;
    }
    // Primero se descartan los trabajos abiertos: uno en cola volvería a indexar
    // el material que el paso siguiente desactiva.
    int cancelled = ingestionJobs.cancelOpenFor(courseCohortId, contentId);
    for (RagDocument active : documents.findActiveByContent(courseCohortId, contentId)) {
      documents.deactivate(active.id());
    }
    LOG.info("Material retirado [contentId={}, jobsDescartados={}]", contentId, cancelled);
  }

  private static boolean isMaterialEvent(String eventType) {
    return UPLOADED.equals(eventType) || UPDATED.equals(eventType) || REMOVED.equals(eventType);
  }

  private static SourceType typeOrNull(JsonNode payload) {
    String raw = text(payload, "type");
    if (isBlank(raw)) {
      return null;
    }
    try {
      return SourceType.valueOf(raw);
    } catch (IllegalArgumentException unknown) {
      return null;
    }
  }

  private static String urlFor(SourceType type, JsonNode payload) {
    return switch (type) {
      case FILE -> text(payload, "downloadUrl");
      case LINK, VIDEO -> text(payload, "url");
    };
  }

  private static String text(JsonNode payload, String field) {
    JsonNode node = payload.get(field);
    return node == null || node.isNull() ? null : node.asText();
  }

  private static UUID uuidOrNull(JsonNode payload, String field) {
    String raw = text(payload, field);
    if (isBlank(raw)) {
      return null;
    }
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  /** Correlación recibida en los headers del evento.
   * @param traceparent header W3C {@code traceparent}
   * @param requestId header {@code X-Request-Id} */
  private record Correlation(String traceparent, String requestId) { }
}
