package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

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
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.mockito.InOrder;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CourseMaterialListenerTest {
  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  private RagMaterialIngestionService materialIngestion;
  private RagDocumentRepository documents;
  private RagIngestionJobRepository ingestionJobs;
  private RagVersionActivationService versions;
  private KafkaConsumedEventsRepository consumedEvents;
  private DeadLetterPublisher deadLetterPublisher;
  private CourseMaterialListener listener;

  @BeforeEach
  void setUp() {
    materialIngestion = mock(RagMaterialIngestionService.class);
    documents = mock(RagDocumentRepository.class);
    ingestionJobs = mock(RagIngestionJobRepository.class);
    versions = mock(RagVersionActivationService.class);
    consumedEvents = mock(KafkaConsumedEventsRepository.class);
    deadLetterPublisher = mock(DeadLetterPublisher.class);
    listener =
        new CourseMaterialListener(
            materialIngestion,
            new RagMaterialRetirementService(documents, ingestionJobs, versions),
            consumedEvents,
            deadLetterPublisher,
            new ObjectMapper());
    when(consumedEvents.tryReserve(any(), any(), any(), any())).thenReturn(true);
  }

  private Map<String, Object> headers() {
    return Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, "req-1");
  }

  private String envelope(String eventType, String payload) {
    return "{\"eventId\":\"" + UUID.randomUUID() + "\","
        + "\"eventType\":\"" + eventType + "\","
        + "\"eventVersion\":1,"
        + "\"timestamp\":\"2026-09-30T11:00:00Z\","
        + "\"producer\":\"tema-02-courses-service\","
        + "\"payload\":" + payload + "}";
  }

  @ParameterizedTest
  @ValueSource(strings = {"req.alpha_123-9", "550e8400-e29b-41d4-a716-446655440000",
      "nombre.apellido", "123456", "curso:123", "intento/123", "pedido 123",
      "ana@alumno.edu", "petición-1"})
  void allowedRequestIdsKeepMaterialIngestionWorking(String requestId) {
    UUID cohort = UUID.randomUUID();
    String body = envelope("COURSE_MATERIAL_UPLOADED",
        "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\",\"type\":\"LINK\","
            + "\"url\":\"https://spring.io\",\"version\":1}");

    listener.onMessage(body, cohort.toString(),
        Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, requestId));

    verify(consumedEvents).tryReserve(any(), eq(KafkaTopics.COURSES_EVENTS),
        eq("COURSE_MATERIAL_UPLOADED"), eq(CourseMaterialListener.CONSUMER_GROUP));
    verify(materialIngestion).enqueue(eq(cohort),
        argThat(source -> requestId.equals(source.correlation().requestId())
            && TRACEPARENT.equals(source.correlation().traceparent())));
    verifyNoInteractions(deadLetterPublisher);
  }

  @ParameterizedTest
  @ValueSource(strings = {"req\n1", "req\r1", "req\t1", "req\u00001", "req\u00851",
      "req\u20281", "req\u20291"})
  void controlCharactersRejectMaterialBeforeReservation(String requestId) {
    UUID cohort = UUID.randomUUID();
    String body = envelope("COURSE_MATERIAL_UPLOADED",
        "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\",\"type\":\"LINK\","
            + "\"url\":\"https://spring.io\",\"version\":1}");

    listener.onMessage(body, cohort.toString(),
        Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, requestId));

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), eq(cohort.toString()),
        eq(body), eq("header X-Request-Id ausente, vacío o de más de 200 caracteres,"
            + " o con caracteres de control o separadores de línea"));
    verifyNoInteractions(consumedEvents, materialIngestion, ingestionJobs, versions, documents);
  }

  @Test
  void enqueuesAnUploadedLink() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\",\"type\":\"LINK\","
                + "\"url\":\"https://spring.io\",\"version\":1}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(source ->
                "c1".equals(source.contentId())
                    && source.sourceType() == SourceType.LINK
                    && "https://spring.io".equals(source.url())
                    && source.version() == 1));
  }

  @Test
  void anUploadedFileUsesTheDownloadUrl() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c2\",\"type\":\"FILE\","
                + "\"downloadUrl\":\"/api/courses/contents/c2/download\",\"version\":2}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(materialIngestion)
        .enqueue(
            eq(cohort),
            argThat(source ->
                "c2".equals(source.contentId())
                    && source.sourceType() == SourceType.FILE
                    && "/api/courses/contents/c2/download".equals(source.url())
                    && source.version() == 2));
  }

  @Test
  void aRemovedMaterialCancelsItsOpenJobsBeforeRetiringIt() {
    UUID cohort = UUID.randomUUID();
    UUID docId = UUID.randomUUID();
    when(ingestionJobs.cancelOpenFor(cohort, "c1")).thenReturn(2);
    when(documents.findNotRetiredByContent(cohort, "c1"))
        .thenReturn(List.of(new RagDocument(
            new RagDocument.Identity(docId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("f", 1, 1, 1, "p"),
            new RagDocument.Lifecycle(true))));
    String body =
        envelope(
            "COURSE_MATERIAL_REMOVED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\"}");

    listener.onMessage(body, cohort.toString(), headers());

    // El orden importa: si un trabajo en cola sobreviviera al descarte, volvería
    // a indexar el material que el paso siguiente retira (#3983: retiro auditado,
    // con retired_at y caché invalidada, en vez de una simple desactivación).
    InOrder order = inOrder(ingestionJobs, versions);
    order.verify(ingestionJobs).cancelOpenFor(cohort, "c1");
    order.verify(versions)
        .retireAll(
            argThat(retired -> retired.size() == 1 && retired.get(0).id().equals(docId)),
            eq(cohort),
            eq(new RagVersionAuditPort.Actor(null, "req-1", TRACEPARENT)),
            eq(CourseMaterialListener.REMOVED_REASON));
  }

  @Test
  void duplicateEventsAreIgnoredAfterReservation() {
    when(consumedEvents.tryReserve(any(), any(), any(), any())).thenReturn(false);
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\",\"type\":\"LINK\","
                + "\"url\":\"https://x\",\"version\":1}");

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
  void anAlreadyPendingMaterialIsLoggedAndNotRequeued() {
    UUID cohort = UUID.randomUUID();
    // Optional.empty() es la respuesta de la cola cuando ese material y versión ya
    // tienen un trabajo pendiente o en curso: es la ruta que el nombre describe.
    when(materialIngestion.enqueue(eq(cohort), any())).thenReturn(Optional.empty());
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\",\"type\":\"LINK\","
                + "\"url\":\"https://x\",\"version\":1}");

    listener.onMessage(body, cohort.toString(), headers());

    // El ACK ya se consumió al reservar el eventId: no se manda a DLQ, porque la
    // deduplicación la garantiza la cola, no el listener.
    verify(materialIngestion).enqueue(eq(cohort), any());
    verify(deadLetterPublisher, never()).send(any(), any(), any(), any());
  }

  @Test
  void aMaterialEventWithoutTypeGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\"}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }

  @Test
  void anUnknownMaterialTypeGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\",\"type\":\"PODCAST\","
                + "\"url\":\"https://x\"}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
  }

  @Test
  void aMaterialEventWhoseCohortIsNotAUuidGoesToDeadLetter() {
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"no-es-uuid\",\"contentId\":\"c1\",\"type\":\"LINK\","
                + "\"url\":\"https://x\"}");

    listener.onMessage(body, "k", headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
  }

  @Test
  void aLinkWithoutUrlGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    String body =
        envelope(
            "COURSE_MATERIAL_UPLOADED",
            "{\"courseCohortId\":\"" + cohort + "\",\"contentId\":\"c1\",\"type\":\"LINK\"}");

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
  }

  @Test
  void aRemovalWithoutCohortOrContentGoesToDeadLetter() {
    String body = envelope("COURSE_MATERIAL_REMOVED", "{\"contentId\":\"c1\"}");

    listener.onMessage(body, "k", headers());

    verify(deadLetterPublisher).send(eq(KafkaTopics.COURSES_EVENTS), any(), any(), any());
    verify(ingestionJobs, never()).cancelOpenFor(any(), any());
  }

  @Test
  void anInvalidEnvelopeGoesToDeadLetter() {
    String body =
        "{\"eventId\":\"not-a-uuid\",\"eventType\":\"COURSE_MATERIAL_UPLOADED\","
            + "\"eventVersion\":1,\"timestamp\":\"2026-09-30T11:00:00Z\","
            + "\"producer\":\"tema-02-courses-service\",\"payload\":{}}";

    listener.onMessage(body, "k", headers());

    verify(deadLetterPublisher).send(any(), any(), any(), any());
    verify(materialIngestion, never()).enqueue(any(), any());
  }
}
