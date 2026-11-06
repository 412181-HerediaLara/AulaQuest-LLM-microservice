package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialVersionGuard;
import ar.edu.utn.frc.tup.piv.llm.configuration.CourseMaterialKafkaConfiguration;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagSourceProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentUploadValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryRef;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryUrl;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.YouTubeUrl;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Headers;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Consumidor idempotente de {@code courses.events} (Tema 02): material
 * publicado ({@code COURSE_MATERIAL_PUBLISHED}), su baja
 * ({@code COURSE_MATERIAL_RETIRED}) y el archivo de cohorte
 * ({@code COURSE_COHORT_ARCHIVED} y el legado {@code COURSE_ARCHIVED}).
 * Valida y deduplica por {@code eventId}; lo inválido va a
 * {@code event_dead_letter}. Corre en una transacción. (HU #3964, LLM-002) */
@Component
@ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
public class CourseMaterialListener {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseMaterialListener.class);
  /** Grupo consumidor propio (contratos-kafka v2 §9). */
  static final String CONSUMER_GROUP = "tema-07-llm-service-group";
  /** Alta de material a indexar por referencia autorizada. */
  private static final String PUBLISHED = "COURSE_MATERIAL_PUBLISHED";
  /** Baja lógica de un material publicado. */
  private static final String RETIRED = "COURSE_MATERIAL_RETIRED";
  /** Archivo de cohorte con el nombre que publica Cursos. */
  private static final String COHORT_ARCHIVED = "COURSE_COHORT_ARCHIVED";
  /** Nombre legado del archivo de cohorte (#7613); se sigue aceptando. */
  private static final String ARCHIVED = "COURSE_ARCHIVED";
  /** Motivo auditado del retiro por baja en Cursos. */
  static final String RETIRED_REASON = "Material retirado en Cursos (COURSE_MATERIAL_RETIRED)";
  /** Motivo auditado del retiro por cohorte archivada (nombre legado). */
  static final String ARCHIVED_REASON = "Cohorte archivada en Cursos (COURSE_ARCHIVED)";
  /** Motivo auditado del retiro por {@code COURSE_COHORT_ARCHIVED}. */
  static final String COHORT_ARCHIVED_REASON =
      "Cohorte archivada en Cursos (COURSE_COHORT_ARCHIVED)";
  /** Estados finales admitidos del archivo de cohorte (adenda §6.1). */
  private static final String STATE_ARCHIVED = "ARCHIVED";
  /** Estado final de cohorte cerrada (adenda §6.1). */
  private static final String STATE_CLOSED = "CLOSED";
  /** Algoritmo de huella admitido por el contrato. */
  private static final String SHA_256 = "SHA-256";
  /** Servicio dueño del material, exigido por el contrato §5.2. */
  private static final String OWNER_SERVICE = "courses-service";

  /** Prefijo de la key del objeto dentro del bucket (§4). */
  private static final String COHORTS_PREFIX = "cohorts/";

  /** Marca con la que se reemplaza la URL prefirmada en el dead-letter. */
  static final String REDACTED_URI = "<redacted>";

  /** Campo del payload con la cohorte (clave de partición). */
  private static final String COURSE_COHORT_ID_FIELD = "course_cohort_id";
  /** Campo de material_id en el payload. */
  private static final String FIELD_MATERIAL_ID = "material_id";
  /** Campo de version en el payload. */
  private static final String FIELD_VERSION = "version";
  /** Campo de uploaded_by en el payload. */
  private static final String FIELD_UPLOADED_BY = "uploaded_by";
  /** Campo de language en el payload. */
  private static final String FIELD_LANGUAGE = "language";

  /** Versión mínima admitida del material (contrato §5.2). */
  private static final int MIN_VERSION = 1;

  /** Longitud máxima del texto de una sección teórica (100.000 caracteres, SDD 10). */
  private static final int MAX_SECTION_TEXT_LENGTH = 100_000;

  /** Tamaño mínimo declarado del material, en bytes. */
  private static final long MIN_SIZE_BYTES = 1L;

  /** Patrón de la key del objeto: {@code cohorts/{courseCohortId}/...} (§4). */
  private static final Pattern OBJECT_KEY = Pattern.compile("^cohorts/[^/]+/.+");
  /** Patrón del nombre visible: sin separadores de ruta (§5.2). */
  private static final Pattern FILE_NAME = Pattern.compile("^[^/\\\\]+$");
  /** Patrón del idioma opcional: ISO 639-1 (§5.2). */
  private static final Pattern LANGUAGE = Pattern.compile("^[a-z]{2}$");
  /** Patrón de la huella SHA-256 declarada: 64 caracteres hexadecimales. */
  private static final Pattern SHA_256_HEX = Pattern.compile("^[a-fA-F0-9]{64}$");

  /** Encola trabajos de ingesta de material. */
  private final RagMaterialIngestionService materialIngestion;

  /** Retira el material dado de baja: jobs pendientes, versiones, auditoría
   * y caché (#3983). */
  private final RagMaterialRetirementService retirement;

  /** Deduplicación del lado consumidor. */
  private final KafkaConsumedEventsRepository consumedEvents;

  /** Destino de los eventos mal formados o inválidos. */
  private final DeadLetterPublisher deadLetterPublisher;

  /** Usado para parsear el envelope del evento recibido. */
  private final ObjectMapper mapper;

  /** Orígenes aceptados además de FILE (contrato v1.4.0, propuestos). */
  private final RagSourceProperties sources;
  /** Registra la organización dueña del curso que declara el evento. */
  private final EventCourseOwnership ownership;
  /** Scope de organización instalado durante el procesamiento del evento. */
  private final OrganizationScopeContext organizationScope;

  /** Sección de Cursos de cada material (V180). */
  private final MaterialSectionRecorder sections;
  /** Guardián de versión monotónica para orden causal (WU-3). */
  private final RagMaterialVersionGuard versionGuard;

  /** @param materialIngestionParam servicio de encolado de ingesta
   * @param retirementParam retiro del material dado de baja
   * @param gateParam deduplicación y organización dueña del curso del evento
   * @param deadLetterPublisherParam destino de eventos inválidos
   * @param mapperParam parser del envelope
   * @param sourcesParam flags de aceptación de LINK/VIDEO (false por defecto) */
  public CourseMaterialListener(
      RagMaterialIngestionService materialIngestionParam,
      RagMaterialRetirementService retirementParam,
      InboundEventGate gateParam,
      DeadLetterPublisher deadLetterPublisherParam,
      ObjectMapper mapperParam,
      RagSourceProperties sourcesParam) {
    this(materialIngestionParam, retirementParam, gateParam, deadLetterPublisherParam,
        mapperParam, sourcesParam, null);
  }

  // Constructor de Spring con soporte opcional de MaterialSectionPort (V180).
  @Autowired
  CourseMaterialListener(
      RagMaterialIngestionService materialIngestionParam,
      RagMaterialRetirementService retirementParam,
      InboundEventGate gateParam,
      DeadLetterPublisher deadLetterPublisherParam,
      ObjectMapper mapperParam,
      RagSourceProperties sourcesParam,
      @Autowired(required = false) MaterialSectionPort sectionsParam) {
    this.materialIngestion = materialIngestionParam;
    this.retirement = retirementParam;
    this.consumedEvents = gateParam.consumedEvents();
    this.deadLetterPublisher = deadLetterPublisherParam;
    this.mapper = mapperParam;
    this.sources = sourcesParam;
    this.ownership = gateParam.ownership();
    this.organizationScope = gateParam.organizationScope();
    this.sections = new MaterialSectionRecorder(sectionsParam);
    this.versionGuard =
        (retirementParam != null && retirementParam.versionGuard() != null)
            ? retirementParam.versionGuard()
            : new RagMaterialVersionGuard(null);
  }

  /** @param rawValue cuerpo crudo del mensaje Kafka (el envelope serializado)
   * @param key clave del mensaje Kafka (courseCohortId)
   * @param headers headers del mensaje, con traceparent y X-Request-Id */
  @KafkaListener(
      topics = KafkaTopics.COURSES_EVENTS,
      groupId = CONSUMER_GROUP,
      containerFactory = CourseMaterialKafkaConfiguration.CONTAINER_FACTORY)
  @Transactional
  public void onMessage(
      @Payload String rawValue,
      @Header(value = "kafka_receivedMessageKey", required = false) String key,
      @Headers Map<String, Object> headers) {
    JsonNode envelope;
    try {
      envelope = mapper.readTree(rawValue);
    } catch (Exception malformed) {
      deadLetter(key, rawValue, "JSON malformado: " + malformed.getMessage(), "malformed_json");
      return;
    }

    String eventType = envelope.path("event_type").asText(null);
    if (!isSupportedEvent(eventType)) {
      if (CourseAiToggledListener.AI_TOGGLED.equals(eventType)) {
        LOG.debug("Evento de courses.events ignorado [eventType={}]", eventType);
      } else {
        LOG.warn(
            "Evento de courses.events ignorado por tipo no soportado [eventType={}]", eventType);
      }
      return;
    }

    UUID eventId = EnvelopeValidation.eventId(envelope);
    Correlation correlation =
        new Correlation(
            EnvelopeValidation.textHeader(headers.get(IdentityHeaders.TRACEPARENT)),
            EnvelopeValidation.textHeader(headers.get(IdentityHeaders.REQUEST_ID)));
    EnvelopeValidation.Rejection rejection =
        EnvelopeValidation.rejectionReason(
            envelope, eventId, correlation.traceparent(), correlation.requestId());
    if (rejection != null) {
      deadLetter(
          key,
          rawValue,
          EnvelopeValidation.rejectionMessage(envelope, rejection),
          rejection.tag());
      return;
    }

    // Sin organización válida en el envelope el curso no se registra: el evento se
    // reintenta y termina en dead-letter.
    String organizationRejection = EnvelopeValidation.organizationRejection(envelope, headers.get(EventEnvelope.ORGANIZATION_FIELD));
    if (organizationRejection != null) {
      deadLetter(key, rawValue, organizationRejection, "organization_id");
      return;
    }
    UUID organizationId = claimCourse(envelope);
    if (organizationId == null) {
      processEvent(envelope, eventType, eventId, correlation, key, rawValue);
      return;
    }
    try (var ignored = organizationScope.bindOrganization(organizationId)) {
      processEvent(envelope, eventType, eventId, correlation, key, rawValue);
    }
  }

  /** @param envelope event envelope
   * @param eventType supported event type
   * @param eventId event identifier
   * @param correlation trace headers
   * @param key partition key
   * @param rawValue raw body for dead-letter */
  private void processEvent(
      JsonNode envelope,
      String eventType,
      UUID eventId,
      Correlation correlation,
      String key,
      String rawValue) {
    boolean isNew =
        consumedEvents.tryReserve(eventId, KafkaTopics.COURSES_EVENTS, eventType, CONSUMER_GROUP);
    if (!isNew) {
      LOG.info("Evento duplicado ignorado [eventId={}, eventType={}]", eventId, eventType);
      return;
    }

    JsonNode payload = envelope.path("payload");
    if (RETIRED.equals(eventType)) {
      retire(payload, correlation, key, rawValue);
    } else if (ARCHIVED.equals(eventType)) {
      archive(payload, correlation, key, rawValue);
    } else if (COHORT_ARCHIVED.equals(eventType)) {
      archiveCohort(payload, correlation, key, rawValue);
    } else {
      enqueue(payload, correlation, key, rawValue);
    }
  }

  /** @param envelope envelope del evento; se registra el dueño del curso
   * @return la organización validada, o {@code null} si el evento no trae curso */
  private UUID claimCourse(JsonNode envelope) {
    String course = text(envelope.path("payload"), COURSE_COHORT_ID_FIELD);
    if (course == null) {
      return null;
    }
    UUID courseId;
    try {
      courseId = UUID.fromString(course);
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
    return ownership.claim(envelope, courseId);
  }

  /** @param payload nodo `payload` de un {@code COURSE_MATERIAL_PUBLISHED}
   * @param correlation headers de correlación del evento
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo, para dead-letter */
  private void enqueue(JsonNode payload, Correlation correlation, String key, String rawValue) {
    SourceType sourceType = resolveSourceType(text(payload, "source_type"));
    if (sourceType == null) {
      deadLetter(
          key,
          rawValue,
          "COURSE_MATERIAL_PUBLISHED con source_type no reconocido",
          "source_type");
      return;
    }
    if (sourceType == SourceType.FILE) {
      enqueueFile(payload, correlation, key, rawValue);
      return;
    }
    if (sourceType == SourceType.SECTION) {
      enqueueSection(payload, correlation, key, rawValue);
      return;
    }
    if (!externalEnabled(sourceType)) {
      // LINK, VIDEO y REPOSITORY se habilitan por configuración. Con el flag
      // apagado el listener los manda a dead-letter en vez de ignorarlos.
      deadLetter(
          key,
          rawValue,
          "COURSE_MATERIAL_PUBLISHED con source_type " + sourceType + " todavía no habilitado",
          "source_disabled");
      return;
    }
    enqueueExternal(payload, sourceType, correlation, key, rawValue);
  }

  /** Encola un material FILE por referencia autorizada (objeto en Cursos).
   * @param payload nodo `payload` de un {@code COURSE_MATERIAL_PUBLISHED}
   * @param correlation headers de correlación del evento
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo, para dead-letter */
  private void enqueueFile(JsonNode payload, Correlation correlation, String key, String rawValue) {
    String courseCohortId = text(payload, COURSE_COHORT_ID_FIELD);
    String materialId = text(payload, FIELD_MATERIAL_ID);
    int version = payload.path(FIELD_VERSION).asInt(0);
    JsonNode object = payload.path("object");
    String bucket = text(object, "bucket");
    String objectKey = text(object, "key");
    String objectUri = text(object, "uri");
    JsonNode contentHash = payload.path("content_hash");
    String algorithm = text(contentHash, "algorithm");
    String hashValue = text(contentHash, "value");
    long sizeBytes = payload.path("size_bytes").asLong(0);
    String mediaType = normalizeMediaType(text(payload, "media_type"));
    String fileName = text(payload, "file_name");
    JsonNode ownershipNode = payload.path("ownership");
    String uploadedBy = text(ownershipNode, FIELD_UPLOADED_BY);
    String ownerService = text(ownershipNode, "owner_service");
    String publishedAt = text(payload, "published_at");
    String language = text(payload, FIELD_LANGUAGE);

    String rejection =
        rejectPublished(
            new Published(
                courseCohortId, materialId, version, bucket, objectKey, objectUri, algorithm,
                hashValue, sizeBytes, mediaType, fileName, uploadedBy, ownerService, publishedAt,
                language));
    if (rejection != null) {
      deadLetter(key, rawValue, rejection, "invalid_published");
      return;
    }
    UUID cohortUuid = isUuid(courseCohortId) ? UUID.fromString(courseCohortId) : null;
    if (cohortUuid != null && versionGuard.isPublicationOutdated(cohortUuid, materialId, version)) {
      LOG.info(
          "Publicación descartada por orden monotónico (versión obsoleta) [materialId={}, version={}]",
          materialId,
          version);
      return;
    }
    sections.record(payload, courseCohortId, materialId);

    UUID uploader = isUuid(uploadedBy) ? UUID.fromString(uploadedBy) : null;
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            materialId,
            SourceType.FILE,
            objectUri,
            null,
            version,
            new RagIngestionJob.Correlation(correlation.traceparent(), correlation.requestId()),
            bucket + "/" + objectKey,
            hashValue,
            mediaType,
            fileName,
            sizeBytes,
            // unit y topic se aceptan por compatibilidad pero no se aplican al
            // RAG.
            null,
            null,
            language,
            null,
            null,
            null,
            null,
            uploader);
    materialIngestion
        .enqueue(UUID.fromString(courseCohortId), source)
        .ifPresentOrElse(
            enqueued ->
                LOG.info(
                    "Material encolado por referencia [materialId={}, version={}]",
                    materialId,
                    version),
            () ->
                LOG.info(
                    "Material ya encolado, evento ignorado [materialId={}, version={}]",
                    materialId,
                    version));
  }

  /** Encola un material LINK, VIDEO o REPOSITORY (contrato v1.6.0); requiere `url`.
   * @param payload nodo `payload` de un {@code COURSE_MATERIAL_PUBLISHED}
   * @param sourceType LINK, VIDEO o REPOSITORY
   * @param correlation headers de correlación del evento
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo, para dead-letter */
  private void enqueueExternal(
      JsonNode payload,
      SourceType sourceType,
      Correlation correlation,
      String key,
      String rawValue) {
    String courseCohortId = text(payload, COURSE_COHORT_ID_FIELD);
    String materialId = text(payload, FIELD_MATERIAL_ID);
    int version = payload.path(FIELD_VERSION).asInt(0);
    String url = text(payload, "url");
    String transcriptUrl = text(payload, "transcript_url");
    JsonNode repository = payload.path("repository");
    String provider = text(repository, "provider");
    String owner = text(repository, "owner");
    String repo = text(repository, "repo");
    String ref = text(repository, "ref");
    String commitSha = text(repository, "commit_sha");
    String path = text(repository, "path");
    String license = text(repository, "license");
    String title = text(payload, "title");
    JsonNode ownershipNode = payload.path("ownership");
    String rejection =
        rejectExternal(
            sourceType,
            new External(
                courseCohortId,
                materialId,
                version,
                url,
                text(ownershipNode, FIELD_UPLOADED_BY),
                text(ownershipNode, "owner_service"),
                text(payload, "published_at"),
                text(payload, FIELD_LANGUAGE),
                provider,
                owner,
                repo,
                ref,
                commitSha,
                path,
                license,
                title));
    if (rejection != null) {
      deadLetter(key, rawValue, rejection, "invalid_published");
      return;
    }
    UUID cohortUuid = isUuid(courseCohortId) ? UUID.fromString(courseCohortId) : null;
    if (cohortUuid != null && versionGuard.isPublicationOutdated(cohortUuid, materialId, version)) {
      LOG.info(
          "Publicación descartada por orden monotónico (versión obsoleta) [materialId={}, version={}]",
          materialId,
          version);
      return;
    }
    sections.record(payload, courseCohortId, materialId);
    String canonicalUrl = url;
    String sourceRef = null;
    String sourcePath = null;
    String sourceLicense = null;
    String displayName = null;
    if (sourceType == SourceType.REPOSITORY) {
      RepositoryRef parsed = RepositoryUrl.parse(url);
      sourceRef = isBlank(commitSha) ? parsed.ref() : commitSha;
      sourcePath = isBlank(path) ? parsed.path() : path;
      sourceLicense = RepositoryDescriptorValidator.storableLicense(license);
      displayName = RepositoryDescriptorValidator.displayName(title, parsed.repo());
      canonicalUrl = RepositoryUrl.canonical(new RepositoryRef(
          parsed.owner(), parsed.repo(), sourceRef, sourcePath));
    }
    String uploadedBy = text(ownershipNode, FIELD_UPLOADED_BY);
    UUID uploader = isUuid(uploadedBy) ? UUID.fromString(uploadedBy) : null;
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            materialId,
            sourceType,
            canonicalUrl,
            transcriptUrl,
            version,
            new RagIngestionJob.Correlation(correlation.traceparent(), correlation.requestId()),
            null,
            null,
            null,
            displayName,
            null,
            // unit y topic se aceptan por compatibilidad pero no se aplican al
            // RAG.
            null,
            null,
            text(payload, FIELD_LANGUAGE),
            sourceRef,
            sourcePath,
            sourceLicense,
            null,
            uploader);
    materialIngestion
        .enqueue(UUID.fromString(courseCohortId), source)
        .ifPresentOrElse(
            enqueued ->
                LOG.info(
                    "Material {} encolado por referencia [materialId={}, version={}]",
                    sourceType,
                    materialId,
                    version),
            () ->
                LOG.info(
                    "Material ya encolado, evento ignorado [materialId={}, version={}]",
                    materialId,
                    version));
  }

  /** Encola un material SECTION con texto inline (HTML o MARKDOWN, SDD 10).
   * @param payload nodo `payload` de un {@code COURSE_MATERIAL_PUBLISHED}
   * @param correlation headers de correlación del evento
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo, para dead-letter */
  private void enqueueSection(
      JsonNode payload,
      Correlation correlation,
      String key,
      String rawValue) {
    String courseCohortId = text(payload, COURSE_COHORT_ID_FIELD);
    String materialId = text(payload, FIELD_MATERIAL_ID);
    int version = payload.path(FIELD_VERSION).asInt(0);
    JsonNode contentNode = payload.path("section_content");
    String format = text(contentNode, "format");
    String sectionText = text(contentNode, "text");
    JsonNode ownershipNode = payload.path("ownership");
    String uploadedBy = text(ownershipNode, FIELD_UPLOADED_BY);
    String ownerService = text(ownershipNode, "owner_service");
    String publishedAt = text(payload, "published_at");
    String language = text(payload, FIELD_LANGUAGE);
    // Los campos de referencia de FILE son exclusivos de ese origen: en SECTION no
    // deben venir. Su presencia invalida el evento y se dead-lettera.
    String url = text(payload, "url");
    String contentHash = text(payload, "content_hash");
    String sizeBytes = text(payload, "size_bytes");
    String mediaType = text(payload, "media_type");
    String fileName = text(payload, "file_name");
    boolean hasObject = payload.hasNonNull("object");

    String rejection =
        rejectSection(
            new SectionPublished(
                courseCohortId, materialId, version, format, sectionText, uploadedBy,
                ownerService, publishedAt, language, url, contentHash, sizeBytes, mediaType,
                fileName, hasObject));
    if (rejection != null) {
      deadLetter(key, rawValue, rejection, "invalid_published");
      return;
    }

    sections.record(payload, courseCohortId, materialId);

    UUID uploader = isUuid(uploadedBy) ? UUID.fromString(uploadedBy) : null;
    String normalizedFormat = format.trim().toUpperCase(Locale.ROOT);
    String title = text(payload, "title");
    String unit = text(payload, "unit");
    String topic = text(payload, "topic");
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            materialId,
            SourceType.SECTION,
            null,
            null,
            version,
            new RagIngestionJob.Correlation(correlation.traceparent(), correlation.requestId()),
            null,
            null,
            null,
            title != null ? title : materialId,
            (long) sectionText.length(),
            unit,
            topic,
            language,
            null,
            null,
            null,
            null,
            uploader);

    ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent section =
        ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent.of(sectionText, normalizedFormat);

    materialIngestion
        .enqueue(UUID.fromString(courseCohortId), source, section)
        .ifPresentOrElse(
            enqueued ->
                LOG.info(
                    "Material SECTION encolado [materialId={}, version={}]",
                    materialId,
                    version),
            () ->
                LOG.info(
                    "Material ya encolado, evento ignorado [materialId={}, version={}]",
                    materialId,
                    version));
  }

  // Campos del descriptor de sección ya parseados (SDD 10).
  private record SectionPublished(
      String courseCohortId,
      String materialId,
      int version,
      String format,
      String text,
      String uploadedBy,
      String ownerService,
      String publishedAt,
      String language,
      // Campos exclusivos de FILE: en SECTION no deben venir.
      String url,
      String contentHash,
      String sizeBytes,
      String mediaType,
      String fileName,
      boolean hasObject) { }

  /** Valida un descriptor de sección teórica (SDD 10).
   * @param section campos de la sección ya parseados
   * @return el motivo de rechazo, o {@code null} si es válido */
  private static String rejectSection(SectionPublished section) {
    String exclusive = rejectExclusiveFileFields(section);
    if (exclusive != null) {
      return exclusive;
    }
    if (!isUuid(section.courseCohortId()) || !isUuid(section.materialId())) {
      return "COURSE_MATERIAL_PUBLISHED sin course_cohort_id o material_id válidos";
    }
    if (section.version() < MIN_VERSION) {
      return "COURSE_MATERIAL_PUBLISHED sin version válida";
    }
    if (isBlank(section.format())
        || (!"HTML".equalsIgnoreCase(section.format()) && !"MARKDOWN".equalsIgnoreCase(section.format()))) {
      return "COURSE_MATERIAL_PUBLISHED con section_content.format no reconocido (se espera HTML o MARKDOWN)";
    }
    if (isBlank(section.text())) {
      return "COURSE_MATERIAL_PUBLISHED con section_content.text vacío";
    }
    if (section.text().length() > MAX_SECTION_TEXT_LENGTH) {
      return "COURSE_MATERIAL_PUBLISHED con section_content.text supera el límite de caracteres";
    }
    if (!isUuid(section.uploadedBy()) || !OWNER_SERVICE.equals(section.ownerService())) {
      return "COURSE_MATERIAL_PUBLISHED sin ownership válido";
    }
    if (!isIsoZ(section.publishedAt())) {
      return "COURSE_MATERIAL_PUBLISHED sin published_at válido";
    }
    if (!isBlank(section.language()) && !LANGUAGE.matcher(section.language()).matches()) {
      return "COURSE_MATERIAL_PUBLISHED con language fuera de ISO 639-1";
    }
    return null;
  }

  /** Rechaza los campos de referencia de {@code FILE} cuando viajan en un
   * {@code SECTION}: el contrato v1.9.0 no los permite en este origen.
   * @param section descriptor de sección ya parseado
   * @return el motivo de rechazo, o {@code null} si no trae campos exclusivos */
  private static String rejectExclusiveFileFields(SectionPublished section) {
    List<String> presentes = new ArrayList<>();
    if (!isBlank(section.url())) {
      presentes.add("url");
    }
    if (!isBlank(section.contentHash())) {
      presentes.add("content_hash");
    }
    if (!isBlank(section.sizeBytes())) {
      presentes.add("size_bytes");
    }
    if (!isBlank(section.mediaType())) {
      presentes.add("media_type");
    }
    if (!isBlank(section.fileName())) {
      presentes.add("file_name");
    }
    if (presentes.isEmpty() && !section.hasObject()) {
      return null;
    }
    return "COURSE_MATERIAL_PUBLISHED con campos de referencia de FILE no permitidos en SECTION"
        + (presentes.isEmpty() ? "" : ": " + String.join(", ", presentes));
  }

  /** Valida un descriptor LINK, VIDEO o REPOSITORY.
   * @param sourceType tipo de origen
   * @param external campos ya parseados
   * @return el motivo de rechazo, o {@code null} */
  private static String rejectExternal(SourceType sourceType, External external) {
    String identity = rejectExternalIdentity(external);
    if (identity != null) {
      return identity;
    }
    String source = rejectExternalSource(sourceType, external);
    if (source != null) {
      return source;
    }
    String ownership = rejectExternalOwnership(external);
    if (ownership != null) {
      return ownership;
    }
    return rejectExternalLanguage(external);
  }

  /** @param external descriptor externo
   * @return el motivo de rechazo, o {@code null} */
  private static String rejectExternalIdentity(External external) {
    if (!isUuid(external.courseCohortId()) || !isUuid(external.materialId())) {
      return "COURSE_MATERIAL_PUBLISHED sin course_cohort_id o material_id válidos";
    }
    if (external.version() < MIN_VERSION) {
      return "COURSE_MATERIAL_PUBLISHED sin version válida";
    }
    return null;
  }

  /** @param sourceType tipo de origen
   * @param external descriptor externo
   * @return el motivo de rechazo, o {@code null} */
  private static String rejectExternalSource(SourceType sourceType, External external) {
    if (isBlank(external.url())) {
      return sourceType == SourceType.REPOSITORY
          ? "COURSE_MATERIAL_PUBLISHED sin url para un origen REPOSITORY"
          : "COURSE_MATERIAL_PUBLISHED sin url para un origen LINK o VIDEO";
    }
    if (sourceType == SourceType.VIDEO && !YouTubeUrl.isSupported(external.url())) {
      return "COURSE_MATERIAL_PUBLISHED con url de VIDEO fuera de YouTube";
    }
    if (sourceType == SourceType.LINK
        && RepositoryDescriptorValidator.isGitHubUrl(external.url())) {
      return "COURSE_MATERIAL_PUBLISHED con url de LINK de GitHub; usar source_type REPOSITORY";
    }
    return sourceType == SourceType.REPOSITORY
        ? RepositoryDescriptorValidator.reject(new RepositoryDescriptorValidator.RepositoryDescriptor(
            external.url(), external.provider(), external.owner(), external.repo(),
            external.ref(), external.commitSha(), external.path(), external.license()))
        : null;
  }

  /** @param external descriptor externo
   * @return el motivo de rechazo, o {@code null} */
  private static String rejectExternalOwnership(External external) {
    if (!isUuid(external.uploadedBy()) || !OWNER_SERVICE.equals(external.ownerService())) {
      return "COURSE_MATERIAL_PUBLISHED sin ownership válido";
    }
    if (!isIsoZ(external.publishedAt())) {
      return "COURSE_MATERIAL_PUBLISHED sin published_at válido";
    }
    return null;
  }

  /** @param external descriptor externo
   * @return el motivo de rechazo, o {@code null} */
  private static String rejectExternalLanguage(External external) {
    if (!isBlank(external.language()) && !LANGUAGE.matcher(external.language()).matches()) {
      return "COURSE_MATERIAL_PUBLISHED con language fuera de ISO 639-1";
    }
    return null;
  }

  /** @param rawSourceType `source_type` declarado, o vacío
   * @return el {@link SourceType} correspondiente, {@code FILE} si falta,
   *     o {@code null} si es desconocido */
  private static SourceType resolveSourceType(String rawSourceType) {
    if (isBlank(rawSourceType)) {
      return SourceType.FILE;
    }
    try {
      return SourceType.valueOf(rawSourceType.trim().toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException unknown) {
      return null;
    }
  }

  /** @param sourceType tipo de origen del material
   * @return {@code true} si el tipo no-FILE está habilitado para consumirse */
  private boolean externalEnabled(SourceType sourceType) {
    return switch (sourceType) {
      case LINK -> sources.linkEnabled();
      case VIDEO -> sources.videoEnabled();
      case REPOSITORY -> sources.repositoryEnabled();
      case FILE, SECTION -> true;
    };
  }

  // Campos del descriptor externo ya parseados.
  private record External(
      String courseCohortId,
      String materialId,
      int version,
      String url,
      String uploadedBy,
      String ownerService,
      String publishedAt,
      String language,
      String provider,
      String owner,
      String repo,
      String ref,
      String commitSha,
      String path,
      String license,
      String title) { }

  /** Orquesta las validaciones del descriptor de `COURSE_MATERIAL_PUBLISHED`.
   * @param published campos del descriptor ya parseados
   * @return el motivo de rechazo, o {@code null} si el descriptor es válido */
  private static String rejectPublished(Published published) {
    String identity = rejectIdentity(published);
    if (identity != null) {
      return identity;
    }
    String object = rejectObject(published);
    if (object != null) {
      return object;
    }
    String metadata = rejectMetadata(published);
    if (metadata != null) {
      return metadata;
    }
    return rejectLanguage(published);
  }

  private static String rejectLanguage(Published published) {
    if (!isBlank(published.language()) && !LANGUAGE.matcher(published.language()).matches()) {
      return "COURSE_MATERIAL_PUBLISHED con language fuera de ISO 639-1";
    }
    return null;
  }

  private static String rejectIdentity(Published published) {
    if (!isUuid(published.courseCohortId()) || !isUuid(published.materialId())) {
      return "COURSE_MATERIAL_PUBLISHED sin course_cohort_id o material_id válidos";
    }
    if (published.version() < MIN_VERSION) {
      return "COURSE_MATERIAL_PUBLISHED sin version válida";
    }
    return null;
  }

  private static String rejectObject(Published published) {
    if (isBlank(published.bucket())
        || isBlank(published.objectKey())
        || !OBJECT_KEY.matcher(published.objectKey()).matches()) {
      return "COURSE_MATERIAL_PUBLISHED sin object.bucket o object.key válidos";
    }
    if (!published.objectKey().startsWith(COHORTS_PREFIX + published.courseCohortId() + "/")) {
      return "COURSE_MATERIAL_PUBLISHED con object.key de otra cohorte";
    }
    if (isBlank(published.objectUri())) {
      return "COURSE_MATERIAL_PUBLISHED sin object.uri";
    }
    return null;
  }

  private static String rejectMetadata(Published published) {
    if (!SHA_256.equals(published.algorithm())
        || !SHA_256_HEX.matcher(nullToEmpty(published.hashValue())).matches()) {
      return "COURSE_MATERIAL_PUBLISHED con content_hash.algorithm o value inválidos";
    }
    if (published.sizeBytes() < MIN_SIZE_BYTES
        || published.sizeBytes() > DocumentUploadValidator.MATERIAL_CONTRACT_MAX_BYTES) {
      return "COURSE_MATERIAL_PUBLISHED con size_bytes fuera del rango del contrato";
    }
    if (!SupportedMediaTypes.isSupported(published.mediaType())) {
      return "COURSE_MATERIAL_PUBLISHED con media_type no soportado por el contrato";
    }
    if (isBlank(published.fileName()) || !FILE_NAME.matcher(published.fileName()).matches()) {
      return "COURSE_MATERIAL_PUBLISHED sin file_name válido";
    }
    if (!isUuid(published.uploadedBy()) || !OWNER_SERVICE.equals(published.ownerService())) {
      return "COURSE_MATERIAL_PUBLISHED sin ownership válido";
    }
    if (!isIsoZ(published.publishedAt())) {
      return "COURSE_MATERIAL_PUBLISHED sin published_at válido";
    }
    return null;
  }

  // Campos del descriptor de COURSE_MATERIAL_PUBLISHED ya parseados.
  private record Published(
      String courseCohortId,
      String materialId,
      int version,
      String bucket,
      String objectKey,
      String objectUri,
      String algorithm,
      String hashValue,
      long sizeBytes,
      String mediaType,
      String fileName,
      String uploadedBy,
      String ownerService,
      String publishedAt,
      String language) { }

  /** @param payload nodo `payload` de un {@code COURSE_MATERIAL_RETIRED}
   * @param correlation headers de correlación del evento
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo, para dead-letter */
  private void retire(JsonNode payload, Correlation correlation, String key, String rawValue) {
    String courseCohortId = text(payload, COURSE_COHORT_ID_FIELD);
    String materialId = text(payload, FIELD_MATERIAL_ID);
    String retiredBy = text(payload, "retired_by");
    int version = payload.path(FIELD_VERSION).asInt(0);
    String retiredAt = text(payload, "retired_at");
    if (!isUuid(courseCohortId)
        || !isUuid(materialId)
        || !isUuid(retiredBy)
        || version < MIN_VERSION
        || !isIsoZ(retiredAt)) {
      deadLetter(
          key,
          rawValue,
          "COURSE_MATERIAL_RETIRED sin course_cohort_id, material_id, retired_by, version"
              + " o retired_at válidos",
          "invalid_retired");
      return;
    }
    UUID cohortUuid = UUID.fromString(courseCohortId);
    if (versionGuard.isRetirementOutdated(cohortUuid, materialId, version)) {
      LOG.info(
          "Retiro descartado por orden monotónico (versión previa a la activa) [materialId={}, version={}]",
          materialId,
          version);
      return;
    }
    retirement.retireMaterial(
        cohortUuid,
        materialId,
        version,
        new RagVersionAuditPort.Actor(
            UUID.fromString(retiredBy), correlation.requestId(), correlation.traceparent()),
        RETIRED_REASON);
  }

  /** Conecta el archivo o cierre de cohorte al retiro por curso (#7613): descarta
   * los trabajos abiertos de la cohorte y retira su material con auditoría.
   * @param payload nodo `payload` de un {@code COURSE_ARCHIVED}
   * @param correlation headers de correlación del evento
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo, para dead-letter */
  private void archive(JsonNode payload, Correlation correlation, String key, String rawValue) {
    String courseCohortId = text(payload, COURSE_COHORT_ID_FIELD);
    String archivedAt = text(payload, "archived_at");
    String finalState = text(payload, "final_state");
    String archivedBy = text(payload, "archived_by");
    if (!isUuid(courseCohortId)
        || !isIsoZ(archivedAt)
        || !isFinalState(finalState)
        || (archivedBy != null && !isUuid(archivedBy))) {
      deadLetter(
          key,
          rawValue,
          "COURSE_ARCHIVED sin course_cohort_id, archived_at o final_state válidos",
          "invalid_archived");
      return;
    }
    RagVersionAuditPort.Actor actor =
        new RagVersionAuditPort.Actor(
            archivedBy == null ? null : UUID.fromString(archivedBy),
            correlation.requestId(),
            correlation.traceparent());
    retirement.retireCourse(UUID.fromString(courseCohortId), actor, ARCHIVED_REASON);
  }

  // Retira el material de una cohorte archivada con el evento real de Cursos
  // (CourseEventPayloads.CourseCohortArchived: course_cohort_id, course_base_id,
  // actor_id, user_ids, archived_at). No trae final_state: el tipo del evento
  // ya dice que la cohorte quedó archivada (LLM-002). Recibe el payload, la
  // correlación, la key y el cuerpo crudo para el dead-letter.
  private void archiveCohort(
      JsonNode payload, Correlation correlation, String key, String rawValue) {
    String courseCohortId = text(payload, COURSE_COHORT_ID_FIELD);
    String archivedAt = text(payload, "archived_at");
    String actorId = text(payload, "actor_id");
    if (!isUuid(courseCohortId) || !isIsoZ(archivedAt) || (actorId != null && !isUuid(actorId))) {
      deadLetter(
          key,
          rawValue,
          "COURSE_COHORT_ARCHIVED sin course_cohort_id, archived_at o actor_id válidos",
          "invalid_archived");
      return;
    }
    RagVersionAuditPort.Actor actor =
        new RagVersionAuditPort.Actor(
            actorId == null ? null : UUID.fromString(actorId),
            correlation.requestId(),
            correlation.traceparent());
    retirement.retireCourse(UUID.fromString(courseCohortId), actor, COHORT_ARCHIVED_REASON);
  }

  /** Cuenta el rechazo por motivo cerrado (IMP-05) y lo envía al dead-letter,
   * redactando la URL prefirmada del payload.
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo del mensaje
   * @param reason motivo del descarte
   * @param reasonTag código cerrado del motivo, apto como etiqueta Prometheus */
  private void deadLetter(String key, String rawValue, String reason, String reasonTag) {
    materialIngestion.recordEventRejection(reasonTag);
    deadLetterPublisher.send(KafkaTopics.COURSES_EVENTS, key, redactObjectUri(rawValue), reason);
  }

  /** Deja en dead-letter, con la URL redactada, un evento que la base rechazó;
   * lo invoca el handler de errores Kafka.
   * @param key clave del mensaje Kafka
   * @param rawValue cuerpo crudo del mensaje
   * @param reason motivo ciego del descarte */
  public void deadLetterUnprocessable(String key, String rawValue, String reason) {
    deadLetter(key, rawValue, reason, "unprocessable");
  }

  /** @param rawValue cuerpo crudo del mensaje
   * @return el mismo cuerpo con {@code payload.object.uri} reemplazado por
   *     {@link #REDACTED_URI}, o el original si no es redactable */
  private String redactObjectUri(String rawValue) {
    try {
      JsonNode root = mapper.readTree(rawValue);
      JsonNode object = root.path("payload").path("object");
      if (object instanceof ObjectNode objectNode && objectNode.hasNonNull("uri")) {
        objectNode.put("uri", REDACTED_URI);
        return mapper.writeValueAsString(root);
      }
    } catch (Exception notRedactable) {
      // Best-effort: si no se puede parsear, se conserva el cuerpo original.
      LOG.debug("No se pudo redactar object.uri del DLQ [{}]", notRedactable.getClass().getSimpleName());
    }
    return rawValue;
  }

  private static boolean isSupportedEvent(String eventType) {
    return PUBLISHED.equals(eventType)
        || RETIRED.equals(eventType)
        || ARCHIVED.equals(eventType)
        || COHORT_ARCHIVED.equals(eventType);
  }

  private static boolean isFinalState(String value) {
    return STATE_ARCHIVED.equals(value) || STATE_CLOSED.equals(value);
  }

  /** Canoniza el {@code media_type} a minúsculas para que el trabajo guarde el
   * valor del contrato: el worker revalida por igualdad y no debe rechazar por
   * diferencias de mayúsculas.
   * @param value tipo declarado por Cursos
   * @return el tipo en minúsculas, o {@code null} si no vino */
  private static String normalizeMediaType(String value) {
    return value == null ? null : value.toLowerCase(Locale.ROOT);
  }

  private static String text(JsonNode payload, String field) {
    JsonNode node = payload.get(field);
    return node == null || node.isNull() ? null : node.asText();
  }

  private static boolean isUuid(String value) {
    if (isBlank(value)) {
      return false;
    }
    try {
      UUID.fromString(value);
      return true;
    } catch (IllegalArgumentException notUuid) {
      return false;
    }
  }

  private static String nullToEmpty(String value) {
    return value == null ? "" : value;
  }

  private static boolean isIsoZ(String value) {
    if (value == null || !value.endsWith("Z")) {
      return false;
    }
    try {
      return Instant.parse(value) != null;
    } catch (DateTimeParseException notIso) {
      return false;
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
