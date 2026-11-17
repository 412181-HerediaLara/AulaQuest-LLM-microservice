package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialVersionGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagSourceProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob.Source;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class CourseMaterialListenerTest {
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final String HASH = "a".repeat(64);

  private RagMaterialIngestionService materialIngestion;
  private RagDocumentRepository documents;
  private RagIngestionJobRepository ingestionJobs;
  private RagVersionActivationService versions;
  private KafkaConsumedEventsRepository consumedEvents;
  private DeadLetterPublisher deadLetterPublisher;
  private CourseMaterialListener listener;
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);

  @BeforeEach
  void setUp() {
    materialIngestion = mock(RagMaterialIngestionService.class);
    documents = mock(RagDocumentRepository.class);
    ingestionJobs = mock(RagIngestionJobRepository.class);
    versions = mock(RagVersionActivationService.class);
    consumedEvents = mock(KafkaConsumedEventsRepository.class);
    deadLetterPublisher = mock(DeadLetterPublisher.class);
    listener = newListener(false, false);
    when(consumedEvents.tryReserve(any(), any(), any(), any())).thenReturn(true);
    when(ownership.claim(any(), any())).thenReturn(TestOrganization.ID);
  }

  private CourseMaterialListener newListener(boolean linkEnabled, boolean videoEnabled) {
    return newListener(linkEnabled, videoEnabled, false);
  }

  private CourseMaterialListener newListener(
      boolean linkEnabled, boolean videoEnabled, boolean repositoryEnabled) {
    RagMaterialVersionGuard versionGuard = new RagMaterialVersionGuard(documents);
    return new CourseMaterialListener(
        materialIngestion,
        new RagMaterialRetirementService(documents, ingestionJobs, versions, versionGuard),
        new InboundEventGate(consumedEvents, ownership, new OrganizationScopeContext()),
        deadLetterPublisher,
        new ObjectMapper(),
        new RagSourceProperties(linkEnabled, videoEnabled, repositoryEnabled),
        null);
  }

  private Map<String, Object> headers() {
    return Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, "req-1");
  }

  private String externalPayload(
      UUID cohort, UUID materialId, String sourceType, String url) {
    return "{\"material_id\":\"" + materialId + "\",\"version\":1,"
        + "\"source_type\":\"" + sourceType + "\","
        + "\"url\":\"" + url + "\","
        + "\"course_cohort_id\":\"" + cohort + "\","
        + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
        + "\"owner_service\":\"courses-service\"},"
        + "\"published_at\":\"2026-10-16T18:46:30Z\"}";
  }

  private String envelope(String eventType, String payload) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\","
        + "\"event_type\":\"" + eventType + "\","
        + "\"event_version\":1,"
        + "\"timestamp\":\"2026-09-30T11:00:00Z\","
        + "\"producer\":\"tema-02-courses-service\","
        + "\"payload\":" + payload + "}";
  }

  private String publishedPayload(UUID cohort, UUID materialId) {
    return "{\"material_id\":\"" + materialId + "\",\"version\":1,"
        + "\"object\":{\"bucket\":\"course-materials\","
        + "\"key\":\"cohorts/" + cohort + "/apunte.pdf\","
        + "\"uri\":\"https://storage.internal/apunte.pdf?sig=1\"},"
        + "\"content_hash\":{\"algorithm\":\"SHA-256\",\"value\":\"" + HASH + "\"},"
        + "\"size_bytes\":2048,\"media_type\":\"application/pdf\",\"file_name\":\"apunte.pdf\","
        + "\"course_cohort_id\":\"" + cohort + "\","
        + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
        + "\"owner_service\":\"courses-service\"},"
        + "\"published_at\":\"2026-10-06T18:46:30Z\"}";
  }

  @Test
  void contradictoryOrganizationHeadersAreRejectedBeforeDedupeOrIngestion() {
    UUID cohort = UUID.randomUUID();
    String body = envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()))
        .replace("\"payload\":", "\"organization_id\":\"" + TestOrganization.ID + "\",\"payload\":");
    var receivedHeaders = new java.util.HashMap<>(headers());
    receivedHeaders.put("organization_id", UUID.randomUUID().toString());

    listener.onMessage(body, cohort.toString(), receivedHeaders);

    verify(deadLetterPublisher).send(eq(ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics.COURSES_EVENTS),
        eq(cohort.toString()), argThat(value -> value.contains("<redacted>") && !value.contains("?sig=")),
        org.mockito.ArgumentMatchers.contains("organization_id"));
    verify(materialIngestion).recordEventRejection("organization_id");
    org.mockito.Mockito.verifyNoMoreInteractions(materialIngestion);
    verify(consumedEvents, never()).tryReserve(any(), any(), any(), any());
  }

  @Test
  void aMaterialEventWithoutOrganizationIsRefusedSoItIsRetriedAndDeadLettered() {
    UUID cohort = UUID.randomUUID();
    org.mockito.Mockito.doThrow(new EventCourseOwnership.MissingOrganizationException("none"))
        .when(ownership).claim(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.eq(cohort));
    String body = envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> listener.onMessage(body, cohort.toString(), headers()))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);

    org.mockito.Mockito.verifyNoInteractions(materialIngestion);
  }

  @Test
  void enqueuesAPublishedMaterialWithItsReferenceDescriptor() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, materialId));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(source ->
                materialId.toString().equals(source.contentId())
                    && source.sourceType() == SourceType.FILE
                    && "https://storage.internal/apunte.pdf?sig=1".equals(source.url())
                    && ("course-materials/cohorts/" + cohort + "/apunte.pdf").equals(
                        source.objectRef())
                    && HASH.equals(source.contentHash())
                    && "application/pdf".equals(source.mediaType())
                    && "apunte.pdf".equals(source.fileName())
                    && source.sizeBytes() == 2048L
                    && source.version() == 1));
  }

  @Test
  void aFileMaterialDoesNotApplyUnitOrTopic() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    String payload =
        publishedPayload(cohort, materialId)
            .replace(
                "\"course_cohort_id\":",
                "\"unit\":\"Unidad 2\",\"topic\":\"Arquitectura\",\"course_cohort_id\":");
    listener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(source -> source.unit() == null && source.topic() == null));
  }

  @Test
  void aLinkMaterialWithTheFlagOffGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            externalPayload(cohort, UUID.randomUUID(), "LINK", "https://example.com/guia"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            any(),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED con source_type LINK todavía no habilitado"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void anEnabledLinkMaterialIsEnqueuedWithItsSourceTypeAndUrl() {
    listener = newListener(true, false);
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    String url = "https://example.com/guia";
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED", externalPayload(cohort, materialId, "LINK", url));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(
                source ->
                    materialId.toString().equals(source.contentId())
                        && source.sourceType() == SourceType.LINK
                        && url.equals(source.url())
                        && source.transcriptUrl() == null
                        && source.objectRef() == null));
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void anEnabledVideoMaterialIsEnqueuedWithItsTranscriptUrl() {
    listener = newListener(false, true);
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            externalPayload(cohort, materialId, "VIDEO", "https://www.youtube.com/watch?v=abc123")
                .replace("\"url\":", "\"transcript_url\":\"https://example.com/subs.vtt\",\"url\":"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(
                source ->
                    source.sourceType() == SourceType.VIDEO
                        && "https://example.com/subs.vtt".equals(source.transcriptUrl())));
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void anEnabledVideoMaterialWithANonYouTubeUrlGoesToDeadLetter() {
    listener = newListener(false, true);
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            externalPayload(cohort, UUID.randomUUID(), "VIDEO", "https://vimeo.com/123456"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            any(),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED con url de VIDEO fuera de YouTube"));
    verify(materialIngestion).recordEventRejection("invalid_published");
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void anEnabledVideoMaterialWithANonHttpUrlGoesToDeadLetter() {
    listener = newListener(false, true);
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            externalPayload(cohort, UUID.randomUUID(), "VIDEO", "ftp://youtube.com/clase"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            any(),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED con url de VIDEO fuera de YouTube"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void anEnabledVideoMaterialWithoutUrlGoesToDeadLetter() {
    listener = newListener(false, true);
    UUID cohort = UUID.randomUUID();
    String payload =
        "{\"material_id\":\""
            + UUID.randomUUID()
            + "\",\"version\":1,\"source_type\":\"VIDEO\",\"course_cohort_id\":\""
            + cohort
            + "\",\"ownership\":{\"uploaded_by\":\""
            + UUID.randomUUID()
            + "\",\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";
    String body = envelope("COURSE_MATERIAL_PUBLISHED", payload);

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            any(),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED sin url para un origen LINK o VIDEO"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void anUnknownSourceTypeGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            externalPayload(cohort, UUID.randomUUID(), "PODCAST", "https://example.com/x"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            any(),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED con source_type no reconocido"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void retiresARetiredMaterialRecordingWhoDidIt() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    UUID docId = UUID.randomUUID();
    UUID retiredBy = UUID.randomUUID();
    when(ingestionJobs.cancelOpenFor(cohort, materialId.toString())).thenReturn(2);
    when(documents.findRetireableByContent(cohort, materialId.toString()))
        .thenReturn(List.of(new RagDocument(
            new RagDocument.Identity(docId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("f", 1, 1, 1, "p"),
            new RagDocument.Lifecycle(true))));
    String body =
        envelope(
            "COURSE_MATERIAL_RETIRED",
            "{\"material_id\":\"" + materialId + "\",\"version\":1,"
                + "\"course_cohort_id\":\"" + cohort + "\","
                + "\"retired_by\":\"" + retiredBy + "\","
                + "\"retired_at\":\"2026-10-06T19:00:00Z\"}");

    listener.onMessage(body, cohort.toString(), headers());

    // El orden importa: si un trabajo en cola sobreviviera al descarte, volvería
    // a indexar el material que el paso siguiente retira.
    InOrder order = inOrder(ingestionJobs, versions);
    order.verify(ingestionJobs).cancelOpenFor(cohort, materialId.toString());
    order.verify(versions)
        .retireAll(
            argThat(retired -> retired.size() == 1 && retired.get(0).id().equals(docId)),
            eq(cohort),
            eq(new RagVersionAuditPort.Actor(retiredBy, "req-1", TRACEPARENT)),
            eq(CourseMaterialListener.RETIRED_REASON));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "req.alpha_123-9",
        "550e8400-e29b-41d4-a716-446655440000",
        "nombre.apellido",
        "123456",
        "curso:123",
        "intento/123",
        "pedido 123",
        "ana@alumno.edu",
        "petición-1"
      })
  void allowedRequestIdsKeepMaterialIngestionWorking(String requestId) {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    listener.onMessage(
        body,
        cohort.toString(),
        Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, requestId));

    verify(consumedEvents)
        .tryReserve(
            any(),
            eq(KafkaTopics.COURSES_EVENTS),
            eq("COURSE_MATERIAL_PUBLISHED"),
            eq(CourseMaterialListener.CONSUMER_GROUP));
    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(
                source ->
                    requestId.equals(source.correlation().requestId())
                        && TRACEPARENT.equals(source.correlation().traceparent())));
    verifyNoInteractions(deadLetterPublisher);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "req\n1", "req\r1", "req\t1", "req\u00001", "req\u00851", "req\u20281", "req\u20291"
      })
  void controlCharactersRejectMaterialBeforeReservation(String requestId) {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    listener.onMessage(
        body,
        cohort.toString(),
        Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, requestId));

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            eq(cohort.toString()),
            any(),
            eq(
                "header X-Request-Id ausente, vacío o de más de 200 caracteres,"
                    + " o con caracteres de control o separadores de línea"));
    verify(materialIngestion).recordEventRejection("request_id");
    verifyNoInteractions(consumedEvents, ingestionJobs, versions, documents);
  }

  @Test
  void aMissingTraceparentIsDeadLetteredAndCounted() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    // Sin header traceparent: la correlación W3C es obligatoria.
    listener.onMessage(body, cohort.toString(), Map.of(IdentityHeaders.REQUEST_ID, "req-1"));

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            eq(cohort.toString()),
            any(),
            eq("header traceparent ausente o no es un W3C Trace Context válido"));
    verify(materialIngestion).recordEventRejection("traceparent");
    verifyNoInteractions(consumedEvents);
  }

  @Test
  void anInvalidTraceparentIsDeadLetteredAndCounted() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    listener.onMessage(
        body,
        cohort.toString(),
        Map.of(
            IdentityHeaders.TRACEPARENT, "not-a-traceparent",
            IdentityHeaders.REQUEST_ID, "req-1"));

    verify(materialIngestion).recordEventRejection("traceparent");
    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
  }

  @Test
  void aRequestIdRejectionIsCountedByItsOwnReason() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    listener.onMessage(
        body,
        cohort.toString(),
        Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, "req\n1"));

    // IMP-05: todo dead-letter se cuenta por motivo cerrado, no solo traceparent.
    verify(materialIngestion).recordEventRejection("request_id");
    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
  }

  @Test
  void anInvalidPayloadIsCountedWhenDeadLettered() {
    UUID cohort = UUID.randomUUID();
    // object.key de otra cohorte: el payload es inválido y va a dead-letter.
    UUID otherCohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("cohorts/" + cohort + "/", "cohorts/" + otherCohort + "/"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion).recordEventRejection("invalid_published");
    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
  }

  @Test
  void aValidEnvelopeDoesNotCountAnyRejection() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion, never()).recordEventRejection(any());
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void aPublishedMaterialWithAnObjectKeyOfAnotherCohortGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    UUID otherCohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("cohorts/" + cohort + "/", "cohorts/" + otherCohort + "/"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void theDeadLetterRedactsThePresignedUrl() {
    UUID cohort = UUID.randomUUID();
    // Hash inválido para forzar el dead-letter del _PUBLISHED.
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"algorithm\":\"SHA-256\"", "\"algorithm\":\"MD5\""));

    listener.onMessage(body, cohort.toString(), headers());

    ArgumentCaptor<String> raw = ArgumentCaptor.forClass(String.class);
    verify(deadLetterPublisher)
        .send(eq(KafkaTopics.COURSES_EVENTS), any(), raw.capture(), any());
    assertThat(raw.getValue())
        .contains(CourseMaterialListener.REDACTED_URI)
        .doesNotContain("https://storage.internal");
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aDocxMaterialIsEnqueuedWithItsFullMediaType() {
    UUID cohort = UUID.randomUUID();
    // Caso real del server (2026-10-15): Cursos publicó un .docx. Desde el contrato
    // v1.3.0 se encola, con el MIME de 71 caracteres que V141 ya admite.
    String docx = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"media_type\":\"application/pdf\"", "\"media_type\":\"" + docx + "\"")
                .replace("apunte.pdf", "resumen backend.docx"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(
                source ->
                    docx.equals(source.mediaType())
                        && "resumen backend.docx".equals(source.fileName())
                        && source.sourceType() == SourceType.FILE));
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void anHtmlMaterialIsEnqueuedWithItsMediaType() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"media_type\":\"application/pdf\"", "\"media_type\":\"text/html\"")
                .replace("apunte.pdf", "unidad.html"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(
                source ->
                    "text/html".equals(source.mediaType())
                        && "unidad.html".equals(source.fileName())
                        && source.sourceType() == SourceType.FILE));
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void anExplicitFileSourceTypeIsEnqueued() {
    UUID cohort = UUID.randomUUID();
    UUID user = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"media_type\"", "\"source_type\":\"FILE\",\"media_type\"")
                .replaceAll("\"uploaded_by\":\"[^\"]+\"", "\"uploaded_by\":\"" + user + "\""));

    listener.onMessage(body, cohort.toString(), headers());

    ArgumentCaptor<Source> source =
        ArgumentCaptor.forClass(Source.class);
    verify(materialIngestion).enqueue(eq(cohort), source.capture());
    assertThat(source.getValue().uploadedBy()).isEqualTo(user);
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void aProposedLinkSourceTypeGoesToDeadLetterUntilItIsSupported() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"media_type\"", "\"source_type\":\"LINK\",\"media_type\""));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            eq(cohort.toString()),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED con source_type LINK todavía no habilitado"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void anUnprocessableEventIsDeadLetteredWithThePresignedUrlRedacted() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    listener.deadLetterUnprocessable(cohort.toString(), body, "COURSE_EVENT_DATA_REJECTED");

    ArgumentCaptor<String> raw = ArgumentCaptor.forClass(String.class);
    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            eq(cohort.toString()),
            raw.capture(),
            eq("COURSE_EVENT_DATA_REJECTED"));
    assertThat(raw.getValue())
        .contains(CourseMaterialListener.REDACTED_URI)
        .doesNotContain("https://storage.internal");
  }

  @Test
  void duplicateEventsAreIgnoredAfterReservation() {
    when(consumedEvents.tryReserve(any(), any(), any(), any())).thenReturn(false);
    UUID cohort = UUID.randomUUID();
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void otherEventTypesAreIgnored() {
    String body = envelope("SOMETHING_ELSE", "{}");

    listener.onMessage(body, "k", headers());

    verify(consumedEvents, never()).tryReserve(any(), any(), any(), any());
    verify(deadLetterPublisher, never()).send(any(), any(), any(), any());
  }

  @Test
  void theLegacyUploadedEventIsNoLongerConsumed() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\"}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aCamelCasePublishedPayloadIsRejectedInsteadOfBeingAcceptedAsCompatibility() {
    UUID cohort = UUID.randomUUID();
    String camelCase =
        publishedPayload(cohort, UUID.randomUUID())
            .replace("material_id", "materialId")
            .replace("content_hash", "contentHash")
            .replace("size_bytes", "sizeBytes")
            .replace("media_type", "mediaType")
            .replace("file_name", "fileName")
            .replace("course_cohort_id", "courseCohortId")
            .replace("uploaded_by", "uploadedBy")
            .replace("owner_service", "ownerService")
            .replace("published_at", "publishedAt");

    listener.onMessage(envelope("COURSE_MATERIAL_PUBLISHED", camelCase), cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void anAlreadyPendingMaterialIsLoggedAndNotRequeued() {
    UUID cohort = UUID.randomUUID();
    when(materialIngestion.enqueue(eq(cohort), any())).thenReturn(Optional.empty());
    String body =
        envelope("COURSE_MATERIAL_PUBLISHED", publishedPayload(cohort, UUID.randomUUID()));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion).enqueue(eq(cohort), any());
    verify(deadLetterPublisher, never()).send(any(), any(), any(), any());
  }

  @Test
  void aPublishedMaterialWithoutObjectGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
                + "\"content_hash\":{\"algorithm\":\"SHA-256\",\"value\":\"" + HASH + "\"},"
                + "\"size_bytes\":2048,\"media_type\":\"application/pdf\",\"file_name\":\"f.pdf\","
                + "\"course_cohort_id\":\"" + cohort + "\"}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aPublishedMaterialWithAWrongHashAlgorithmGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"SHA-256\"", "\"MD5\""));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aPublishedMaterialWithSizeBytesOverTheContractLimitGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    // El contrato de ingesta con Cursos admite size_bytes <= 20 MB (20971520).
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"size_bytes\":2048", "\"size_bytes\":20971521"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aPublishedMaterialWithSizeBytesAtTheContractLimitIsEnqueued() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"size_bytes\":2048", "\"size_bytes\":20971520"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion).enqueue(eq(cohort), argThat(source -> source.sizeBytes() == 20971520L));
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void aPublishedMaterialWithAMediaTypeOutsideTheContractGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"application/pdf\"", "\"image/gif\""));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            any(),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED con media_type no soportado por el contrato"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aPublishedMaterialWithAPdfMediaTypeInDifferentCaseIsEnqueued() {
    // El contrato fija `application/pdf` en minúsculas; el consumidor lo acepta
    // sin distinguir mayúsculas para no rechazar emisores que las cambian.
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"application/pdf\"", "\"Application/PDF\""));

    listener.onMessage(body, cohort.toString(), headers());

    // El trabajo debe guardar el media_type canonizado (minúsculas): el worker
    // revalida por igualdad y no debe caer en UNSUPPORTED_MEDIA_TYPE.
    verify(materialIngestion)
        .enqueue(eq(cohort), argThat(source -> "application/pdf".equals(source.mediaType())));
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void aPublishedMaterialWithACohortThatIsNotAUuidGoesToDeadLetter() {
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
                + "\"object\":{\"bucket\":\"course-materials\",\"key\":\"cohorts/x/f.pdf\","
                + "\"uri\":\"https://storage/f.pdf\"},"
                + "\"content_hash\":{\"algorithm\":\"SHA-256\",\"value\":\"" + HASH + "\"},"
                + "\"size_bytes\":2048,\"media_type\":\"application/pdf\",\"file_name\":\"f.pdf\","
                + "\"course_cohort_id\":\"no-es-uuid\"}");

    listener.onMessage(body, "k", headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
  }

  @Test
  void aRetiredMaterialWithoutCohortOrMaterialIdGoesToDeadLetter() {
    String body = envelope("COURSE_MATERIAL_RETIRED", "{\"version\":1}");

    listener.onMessage(body, "k", headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(ingestionJobs, never()).cancelOpenFor(any(), any());
  }

  @Test
  void aRetiredMaterialWithoutVersionGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_RETIRED",
            "{\"material_id\":\"" + UUID.randomUUID() + "\",\"course_cohort_id\":\"" + cohort + "\","
                + "\"retired_by\":\"" + UUID.randomUUID() + "\","
                + "\"retired_at\":\"2026-10-06T19:00:00Z\"}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(ingestionJobs, never()).cancelOpenFor(any(), any());
  }

  @Test
  void aRetiredMaterialWithoutRetiredAtGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_RETIRED",
            "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
                + "\"course_cohort_id\":\"" + cohort + "\","
                + "\"retired_by\":\"" + UUID.randomUUID() + "\"}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(ingestionJobs, never()).cancelOpenFor(any(), any());
  }

  @Test
  void archivesACohortAndRetiresItsMaterial() {
    UUID cohort = UUID.randomUUID();
    UUID archivedBy = UUID.randomUUID();
    UUID docId = UUID.randomUUID();
    when(ingestionJobs.cancelOpenForCourse(cohort)).thenReturn(3);
    when(documents.findNotRetiredByCourse(cohort))
        .thenReturn(
            List.of(
                new RagDocument(
                    new RagDocument.Identity(docId, cohort, OffsetDateTime.now()),
                    new RagDocument.Metadata("f", 1, 1, 1, "p"),
                    new RagDocument.Lifecycle(true))));
    String body =
        envelope(
            "COURSE_ARCHIVED",
            "{\"course_cohort_id\":\"" + cohort + "\","
                + "\"archived_at\":\"2026-10-06T20:00:00Z\","
                + "\"final_state\":\"ARCHIVED\","
                + "\"archived_by\":\"" + archivedBy + "\"}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(ingestionJobs).cancelOpenForCourse(cohort);
    verify(versions)
        .retireAll(
            argThat(retired -> retired.size() == 1 && retired.get(0).id().equals(docId)),
            eq(cohort),
            eq(new RagVersionAuditPort.Actor(archivedBy, "req-1", TRACEPARENT)),
            eq(CourseMaterialListener.ARCHIVED_REASON));
  }

  /** Sobre tal como lo publica Cursos (CohortArchivedDispatcher + KafkaEventWire):
   * producer {@code tema-02-cursos-matricula}, payload {@code CourseCohortArchived}
   * en snake_case y sin {@code final_state} ni {@code archived_by} (LLM-002). */
  private String cohortArchivedFromCourses(UUID cohort, String actorField) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\","
        + "\"event_type\":\"COURSE_COHORT_ARCHIVED\","
        + "\"event_version\":1,"
        + "\"timestamp\":\"2026-10-31T22:04:15.123456Z\","
        + "\"producer\":\"tema-02-cursos-matricula\","
        + "\"payload\":{\"course_cohort_id\":\"" + cohort + "\","
        + "\"course_base_id\":\"" + UUID.randomUUID() + "\","
        + actorField
        + "\"user_ids\":[\"" + UUID.randomUUID() + "\"],"
        + "\"archived_at\":\"2026-10-31T22:04:15.120034Z\"}}";
  }

  @Test
  void theCohortArchivedEventPublishedByCoursesRetiresTheCohortMaterial() {
    UUID cohort = UUID.randomUUID();
    UUID actor = UUID.randomUUID();
    UUID docId = UUID.randomUUID();
    when(ingestionJobs.cancelOpenForCourse(cohort)).thenReturn(1);
    when(documents.findNotRetiredByCourse(cohort))
        .thenReturn(
            List.of(
                new RagDocument(
                    new RagDocument.Identity(docId, cohort, OffsetDateTime.now()),
                    new RagDocument.Metadata("f", 1, 1, 1, "p"),
                    new RagDocument.Lifecycle(true))));

    listener.onMessage(
        cohortArchivedFromCourses(cohort, "\"actor_id\":\"" + actor + "\","),
        cohort.toString(),
        headers());

    verify(deadLetterPublisher, never()).send(any(), any(), any(), any());
    verify(ingestionJobs).cancelOpenForCourse(cohort);
    verify(versions)
        .retireAll(
            argThat(retired -> retired.size() == 1 && retired.get(0).id().equals(docId)),
            eq(cohort),
            eq(new RagVersionAuditPort.Actor(actor, "req-1", TRACEPARENT)),
            eq(CourseMaterialListener.COHORT_ARCHIVED_REASON));
  }

  @Test
  void theCohortArchivedEventWithoutActorStillRetiresTheCohortMaterial() {
    UUID cohort = UUID.randomUUID();

    listener.onMessage(cohortArchivedFromCourses(cohort, ""), cohort.toString(), headers());

    verify(deadLetterPublisher, never()).send(any(), any(), any(), any());
    verify(ingestionJobs).cancelOpenForCourse(cohort);
  }

  @Test
  void theCohortArchivedEventWithAnInvalidActorGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();

    listener.onMessage(
        cohortArchivedFromCourses(cohort, "\"actor_id\":\"no-uuid\","),
        cohort.toString(),
        headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(ingestionJobs, never()).cancelOpenForCourse(any());
  }

  @Test
  void archivingACohortAlsoDeletesTheStudentsOwnNotebookSources() {
    var notebooks = org.mockito.Mockito.mock(
        ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService.class);
    listener.setNotebookSources(notebooks);
    UUID cohort = UUID.randomUUID();
    when(notebooks.deleteCohort(cohort)).thenReturn(3);

    listener.onMessage(cohortArchivedFromCourses(cohort, ""), cohort.toString(), headers());

    verify(notebooks).deleteCohort(cohort);
    verify(deadLetterPublisher, never()).send(any(), any(), any(), any());
  }

  @Test
  void theLegacyArchivedEventAlsoDeletesTheNotebookSources() {
    var notebooks = org.mockito.Mockito.mock(
        ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService.class);
    listener.setNotebookSources(notebooks);
    UUID cohort = UUID.randomUUID();

    listener.onMessage(envelope("COURSE_ARCHIVED", "{\"course_cohort_id\":\"" + cohort + "\","
        + "\"archived_at\":\"2026-10-06T20:00:00Z\",\"final_state\":\"ARCHIVED\","
        + "\"archived_by\":\"" + UUID.randomUUID() + "\"}"), cohort.toString(), headers());

    verify(notebooks).deleteCohort(cohort);
  }

  @Test
  void anInvalidArchivedEventDeletesNoNotebookSource() {
    var notebooks = org.mockito.Mockito.mock(
        ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService.class);
    listener.setNotebookSources(notebooks);

    listener.onMessage(envelope("COURSE_COHORT_ARCHIVED", "{\"archived_at\":\"2026-10-31T22:04:15Z\"}"), "k", headers());

    verify(notebooks, never()).deleteCohort(any());
  }

  @Test
  void theCohortArchivedEventWithoutCohortGoesToDeadLetter() {
    String body = envelope("COURSE_COHORT_ARCHIVED", "{\"archived_at\":\"2026-10-31T22:04:15Z\"}");

    listener.onMessage(body, "k", headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(ingestionJobs, never()).cancelOpenForCourse(any());
  }

  @Test
  void anArchivedCohortWithoutCohortIdOrFinalStateGoesToDeadLetter() {
    String body = envelope("COURSE_ARCHIVED", "{\"final_state\":\"ARCHIVED\"}");

    listener.onMessage(body, "k", headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(ingestionJobs, never()).cancelOpenForCourse(any());
  }

  @Test
  void aPublishedMaterialWithAnInvalidLanguageGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace(
                    "\"published_at\":\"2026-10-06T18:46:30Z\"",
                    "\"published_at\":\"2026-10-06T18:46:30Z\",\"language\":\"ESP\""));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aPublishedMaterialWithAValidLanguageIsEnqueued() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace(
                    "\"published_at\":\"2026-10-06T18:46:30Z\"",
                    "\"published_at\":\"2026-10-06T18:46:30Z\",\"language\":\"es\""));

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion).enqueue(eq(cohort), argThat(source -> "es".equals(source.language())));
  }

  @Test
  void aPublishedMaterialWithoutOwnershipGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replaceAll(",\"ownership\":\\{.*?\\}", ""));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aPublishedMaterialWithAForeignOwnerServiceGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"owner_service\":\"courses-service\"", "\"owner_service\":\"otro\""));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aPublishedMaterialWithANonUtcTimestampGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_PUBLISHED",
            publishedPayload(cohort, UUID.randomUUID())
                .replace("\"2026-10-06T18:46:30Z\"", "\"2026-10-06T18:46:30\""));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void anInvalidEnvelopeGoesToDeadLetter() {
    String body =
        "{\"event_id\":\"not-a-uuid\",\"event_type\":\"COURSE_MATERIAL_PUBLISHED\","
            + "\"event_version\":1,\"timestamp\":\"2026-09-30T11:00:00Z\","
            + "\"producer\":\"tema-02-courses-service\",\"payload\":{}}";

    listener.onMessage(body, "k", headers());

    verify(deadLetterPublisher).send(any(), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aRepositoryMaterialIsEnqueuedWithRefPathAndLicense() {
    CourseMaterialListener repositoryListener = newListener(false, false, true);
    when(materialIngestion.enqueue(any(), any())).thenReturn(Optional.empty());
    UUID cohort = UUID.randomUUID();
    UUID material = UUID.randomUUID();
    UUID uploader = UUID.randomUUID();
    String commit = "9c1f2ab7e4d3c8b5a6f7e8d9c0b1a2f3e4d5c6b7";
    String payload =
        "{\"material_id\":\"" + material + "\",\"version\":1,"
            + "\"source_type\":\"REPOSITORY\","
            + "\"title\":\"Apuntes de Arquitectura\","
            + "\"url\":\"https://github.com/utn-frc/apuntes/tree/" + commit + "\","
            + "\"repository\":{\"provider\":\"GITHUB\",\"owner\":\"utn-frc\",\"repo\":\"apuntes\","
            + "\"ref\":\"main\",\"commit_sha\":\"" + commit + "\","
            + "\"path\":\"docs/02-arquitectura\",\"license\":\"CC-BY-4.0\"},"
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + uploader + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    repositoryListener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    ArgumentCaptor<Source> source =
        ArgumentCaptor.forClass(Source.class);
    verify(materialIngestion).enqueue(eq(cohort), source.capture());
    assertThat(source.getValue().sourceType()).isEqualTo(SourceType.REPOSITORY);
    assertThat(source.getValue().sourceRef()).isEqualTo(commit);
    assertThat(source.getValue().sourcePath()).isEqualTo("docs/02-arquitectura");
    assertThat(source.getValue().license()).isEqualTo("CC-BY-4.0");
    assertThat(source.getValue().fileName()).isEqualTo("Apuntes de Arquitectura");
    assertThat(source.getValue().uploadedBy()).isEqualTo(uploader);
  }

  @Test
  void aLongRepositoryTitleIsTruncatedToTheColumnLimit() {
    CourseMaterialListener repositoryListener = newListener(false, false, true);
    when(materialIngestion.enqueue(any(), any())).thenReturn(Optional.empty());
    UUID cohort = UUID.randomUUID();
    String commit = "9c1f2ab7e4d3c8b5a6f7e8d9c0b1a2f3e4d5c6b7";
    String title = "x".repeat(300);
    String payload =
        "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"source_type\":\"REPOSITORY\",\"title\":\"" + title + "\","
            + "\"url\":\"https://github.com/utn-frc/apuntes/tree/" + commit + "\","
            + "\"repository\":{\"provider\":\"GITHUB\",\"owner\":\"utn-frc\","
            + "\"repo\":\"apuntes\",\"ref\":\"main\",\"commit_sha\":\"" + commit + "\"},"
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    repositoryListener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    ArgumentCaptor<Source> source =
        ArgumentCaptor.forClass(Source.class);
    verify(materialIngestion).enqueue(eq(cohort), source.capture());
    assertThat(source.getValue().fileName()).hasSize(255);
  }

  @Test
  void aRepositoryMaterialWithACommitShaDifferentFromTheUrlGoesToDeadLetter() {
    CourseMaterialListener repositoryListener = newListener(false, false, true);
    UUID cohort = UUID.randomUUID();
    String urlSha = "1111111111111111111111111111111111111111";
    String payloadSha = "2222222222222222222222222222222222222222";
    String payload =
        "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"source_type\":\"REPOSITORY\","
            + "\"url\":\"https://github.com/utn-frc/apuntes/tree/" + urlSha + "\","
            + "\"repository\":{\"provider\":\"GITHUB\",\"owner\":\"utn-frc\",\"repo\":\"apuntes\","
            + "\"ref\":\"main\",\"commit_sha\":\"" + payloadSha + "\"},"
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    repositoryListener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(),
        eq("COURSE_MATERIAL_PUBLISHED con commit_sha distinto de la url"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aRepositoryMaterialWithoutCommitShaGoesToDeadLetter() {
    CourseMaterialListener repositoryListener = newListener(false, false, true);
    UUID cohort = UUID.randomUUID();
    String payload =
        "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"source_type\":\"REPOSITORY\","
            + "\"url\":\"https://github.com/utn-frc/apuntes\","
            + "\"repository\":{\"provider\":\"GITHUB\",\"owner\":\"utn-frc\",\"repo\":\"apuntes\","
            + "\"ref\":\"main\"},"
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    repositoryListener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(),
        eq("COURSE_MATERIAL_PUBLISHED con REPOSITORY sin commit_sha válido"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aRepositoryMaterialWithAnUnsafePathGoesToDeadLetter() {
    CourseMaterialListener repositoryListener = newListener(false, false, true);
    UUID cohort = UUID.randomUUID();
    String commit = "9c1f2ab7e4d3c8b5a6f7e8d9c0b1a2f3e4d5c6b7";
    String payload =
        "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"source_type\":\"REPOSITORY\","
            + "\"url\":\"https://github.com/utn-frc/apuntes/tree/" + commit + "\","
            + "\"repository\":{\"provider\":\"GITHUB\",\"owner\":\"utn-frc\",\"repo\":\"apuntes\","
            + "\"ref\":\"main\",\"commit_sha\":\"" + commit + "\",\"path\":\"../privado\"},"
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    repositoryListener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(),
        eq("COURSE_MATERIAL_PUBLISHED con REPOSITORY y path inválido"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aRepositoryMaterialWithATooLongLicenseIsEnqueuedWithoutLicense() {
    CourseMaterialListener repositoryListener = newListener(false, false, true);
    when(materialIngestion.enqueue(any(), any())).thenReturn(Optional.empty());
    UUID cohort = UUID.randomUUID();
    String commit = "9c1f2ab7e4d3c8b5a6f7e8d9c0b1a2f3e4d5c6b7";
    String payload =
        "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"source_type\":\"REPOSITORY\","
            + "\"url\":\"https://github.com/utn-frc/apuntes/tree/" + commit + "\","
            + "\"repository\":{\"provider\":\"GITHUB\",\"owner\":\"utn-frc\",\"repo\":\"apuntes\","
            + "\"ref\":\"main\",\"commit_sha\":\"" + commit + "\","
            + "\"license\":\"LicenseRef-" + "x".repeat(80) + "\"},"
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    repositoryListener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    ArgumentCaptor<Source> source =
        ArgumentCaptor.forClass(Source.class);
    verify(materialIngestion).enqueue(eq(cohort), source.capture());
    assertThat(source.getValue().license()).isNull();
    assertThat(source.getValue().url())
        .isEqualTo("https://github.com/utn-frc/apuntes/tree/" + commit);
  }

  @Test
  void aGitHubLinkGoesToDeadLetter() {
    CourseMaterialListener listener = newListener(true, false, false);
    UUID cohort = UUID.randomUUID();
    String payload =
        "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"source_type\":\"LINK\","
            + "\"url\":\"https://github.com/utn-frc/apuntes\","
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    listener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(),
        eq("COURSE_MATERIAL_PUBLISHED con url de LINK de GitHub; usar source_type REPOSITORY"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aGitHubRawLinkGoesToDeadLetter() {
    CourseMaterialListener listener = newListener(true, false, false);
    UUID cohort = UUID.randomUUID();
    String payload =
        "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"source_type\":\"LINK\","
            + "\"url\":\"https://raw.githubusercontent.com/utn-frc/apuntes/main/guia.md\","
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    listener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(),
        eq("COURSE_MATERIAL_PUBLISHED con url de LINK de GitHub; usar source_type REPOSITORY"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aRepositoryMaterialWithANonGitHubUrlGoesToDeadLetter() {
    CourseMaterialListener repositoryListener = newListener(false, false, true);
    UUID cohort = UUID.randomUUID();
    String payload =
        "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"source_type\":\"REPOSITORY\","
            + "\"url\":\"https://gitlab.com/utn-frc/apuntes\","
            + "\"repository\":{\"owner\":\"utn-frc\",\"repo\":\"apuntes\",\"ref\":\"main\"},"
            + "\"course_cohort_id\":\"" + cohort + "\","
            + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\","
            + "\"owner_service\":\"courses-service\"},"
            + "\"published_at\":\"2026-10-16T18:46:30Z\"}";

    repositoryListener.onMessage(
        envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(),
        eq("COURSE_MATERIAL_PUBLISHED con url de REPOSITORY fuera de GitHub"));
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void aiToggleIsIgnoredWithoutReservationOrDeadLetter() {
    listener.onMessage(envelope("COURSE_COHORT_AI_TOGGLED", "{}"), "key", headers());
    verify(consumedEvents, never()).tryReserve(any(), any(), any(), any());
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void publishedEventIsDiscardedWhenOutdatedVersion() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    when(documents.ownedActiveVersion(cohort, materialId.toString())).thenReturn(Optional.of(2));

    // Evento de publicación para versión 1 cuando ya la versión 2 está activa
    String payload = publishedPayload(cohort, materialId); // versión 1
    listener.onMessage(envelope("COURSE_MATERIAL_PUBLISHED", payload), cohort.toString(), headers());

    // Se descarta y no se encola
    verify(materialIngestion, never()).enqueue(any(), any());
    verifyNoInteractions(deadLetterPublisher);
  }

  @Test
  void retiredEventIsDiscardedWhenOutdatedVersion() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    when(documents.ownedActiveVersion(cohort, materialId.toString())).thenReturn(Optional.of(2));

    // Evento desordenado de retiro para versión 1
    String retiredPayload =
        "{\"course_cohort_id\":\"" + cohort + "\",\"material_id\":\"" + materialId + "\","
            + "\"retired_by\":\"" + UUID.randomUUID() + "\",\"version\":1,"
            + "\"retired_at\":\"2026-10-20T10:00:00Z\"}";

    listener.onMessage(envelope("COURSE_MATERIAL_RETIRED", retiredPayload), cohort.toString(), headers());

    // No debe retirar el material ni ir a DLQ
    verify(documents, never()).findRetireableByContent(any(), any());
    verify(versions, never()).retireAll(any(), any(), any(), any());
    verifyNoInteractions(deadLetterPublisher);
  }
}
