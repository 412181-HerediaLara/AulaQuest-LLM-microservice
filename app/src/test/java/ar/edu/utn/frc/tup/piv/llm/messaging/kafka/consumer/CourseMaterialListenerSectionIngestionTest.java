package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialVersionGuard;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagSourceProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Pruebas unitarias de consumo de COURSE_MATERIAL_PUBLISHED con source_type SECTION (SDD 10).
 */
class CourseMaterialListenerSectionIngestionTest {

  private static final String TRACEPARENT =
      "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";

  private final RagMaterialIngestionService ingestion = mock(RagMaterialIngestionService.class);
  private final KafkaConsumedEventsRepository consumed = mock(KafkaConsumedEventsRepository.class);
  private final DeadLetterPublisher deadLetters = mock(DeadLetterPublisher.class);
  private final MaterialSectionPort sections = mock(MaterialSectionPort.class);
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);
  private CourseMaterialListener listener;

  @BeforeEach
  void setUp() {
    listener =
        new CourseMaterialListener(
            ingestion,
            new RagMaterialRetirementService(
                mock(RagDocumentRepository.class),
                mock(RagIngestionJobRepository.class),
                mock(RagVersionActivationService.class)),
            new InboundEventGate(consumed, ownership, new OrganizationScopeContext()),
            deadLetters,
            new ObjectMapper(),
            new RagSourceProperties(false, false, false),
            sections);
    when(consumed.tryReserve(any(), any(), any(), any())).thenReturn(true);
    when(ingestion.enqueue(any(), any())).thenReturn(Optional.empty());
    when(ownership.claim(any(), any())).thenReturn(TestOrganization.ID);
  }

  private static Map<String, Object> headers() {
    return Map.of(
        IdentityHeaders.ORGANIZATION_ID, TestOrganization.ID.toString(),
        "traceparent", TRACEPARENT,
        "X-Request-Id", "req-section-1");
  }

  private static String envelope(String payload) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\",\"event_type\":\"COURSE_MATERIAL_PUBLISHED\","
        + "\"event_version\":1,\"timestamp\":\"2026-11-04T12:00:00Z\",\"producer\":\"tema-02-courses-service\","
        + "\"payload\":" + payload + "}";
  }

  private static String sectionPayload(
      UUID cohort, UUID materialId, int version, String format, String text) {
    return "{"
        + "\"material_id\":\"" + materialId + "\","
        + "\"version\":" + version + ","
        + "\"source_type\":\"SECTION\","
        + "\"course_cohort_id\":\"" + cohort + "\","
        + "\"course_section_id\":\"" + materialId + "\","
        + "\"unit\":\"Unidad 1\","
        + "\"title\":\"Introducción\","
        + "\"topic\":\"Arquitectura\","
        + "\"language\":\"es\","
        + "\"section_content\":{"
        + "\"format\":\"" + format + "\","
        + "\"text\":\"" + text + "\""
        + "},"
        + "\"ownership\":{"
        + "\"uploaded_by\":\"" + UUID.randomUUID() + "\","
        + "\"owner_service\":\"courses-service\""
        + "},"
        + "\"published_at\":\"2026-11-04T12:00:00Z\""
        + "}";
  }

  @ParameterizedTest
  @ValueSource(strings = {"HTML", "html", "MARKDOWN", "markdown"})
  void validSectionIsEnqueuedWithItsContentAndFormat(String format) {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    String body = envelope(sectionPayload(cohort, materialId, 2, format, "Contenido teorico"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(ingestion)
        .enqueue(
            eq(cohort),
            argThat(
                source ->
                    materialId.toString().equals(source.contentId())
                        && source.sourceType() == SourceType.SECTION
                        && source.version() == 2),
            eq(ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent.of("Contenido teorico", format.toUpperCase())));
    verify(sections).putPlacement(eq(cohort), eq(materialId.toString()), any());
    verify(deadLetters, never()).send(any(), any(), any(), any());
  }

  @Test
  void sectionWithUnsupportedFormatGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    String body = envelope(sectionPayload(cohort, materialId, 1, "PDF", "texto"));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetters)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            eq(cohort.toString()),
            any(),
            eq(
                "COURSE_MATERIAL_PUBLISHED con section_content.format no reconocido"
                    + " (se espera HTML o MARKDOWN)"));
    verify(ingestion, never()).enqueue(any(), any(), any());
  }

  @Test
  void sectionWithBlankTextGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    String body = envelope(sectionPayload(cohort, materialId, 1, "HTML", "   "));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetters)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            eq(cohort.toString()),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED con section_content.text vacío"));
    verify(ingestion, never()).enqueue(any(), any(), any());
  }

  @Test
  void sectionWithTextExceedingCharacterLimitGoesToDeadLetter() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    String hugeText = "a".repeat(100_001);
    String body = envelope(sectionPayload(cohort, materialId, 1, "HTML", hugeText));

    listener.onMessage(body, cohort.toString(), headers());

    verify(deadLetters)
        .send(
            eq(KafkaTopics.COURSES_EVENTS),
            eq(cohort.toString()),
            any(),
            eq("COURSE_MATERIAL_PUBLISHED con section_content.text supera el límite de caracteres"));
    verify(ingestion, never()).enqueue(any(), any(), any());
  }

  @Test
  void outdatedSectionPublicationIsDroppedWithoutTouchingPlacementNorQueue() {
    UUID cohort = UUID.randomUUID();
    UUID materialId = UUID.randomUUID();
    RagMaterialDocumentPort documents = mock(RagMaterialDocumentPort.class);
    when(documents.ownedActiveVersion(cohort, materialId.toString())).thenReturn(Optional.of(3));
    CourseMaterialListener guarded =
        new CourseMaterialListener(
            ingestion,
            new RagMaterialRetirementService(
                mock(RagDocumentRepository.class),
                mock(RagIngestionJobRepository.class),
                mock(RagVersionActivationService.class),
                new RagMaterialVersionGuard(documents)),
            new InboundEventGate(consumed, ownership, new OrganizationScopeContext()),
            deadLetters,
            new ObjectMapper(),
            new RagSourceProperties(false, false, false),
            sections);

    guarded.onMessage(
        envelope(sectionPayload(cohort, materialId, 2, "HTML", "Contenido viejo")),
        cohort.toString(),
        headers());

    verify(ingestion, never()).enqueue(any(), any(), any());
    verify(sections, never()).putPlacement(any(), any(), any());
    verify(deadLetters, never()).send(any(), any(), any(), any());
  }
}
