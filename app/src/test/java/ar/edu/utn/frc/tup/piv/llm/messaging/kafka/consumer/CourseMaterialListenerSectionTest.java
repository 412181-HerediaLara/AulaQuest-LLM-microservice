package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialRetirementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagVersionActivationService;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagSourceProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** La sección de Cursos de cada material queda guardada al recibir el evento
 * (V180), para que el agente cite solo material de secciones abiertas. */
class CourseMaterialListenerSectionTest {
  private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final String HASH = "a".repeat(64);

  private final RagMaterialIngestionService ingestion = mock(RagMaterialIngestionService.class);
  private final KafkaConsumedEventsRepository consumed = mock(KafkaConsumedEventsRepository.class);
  private final DeadLetterPublisher deadLetters = mock(DeadLetterPublisher.class);
  private final MaterialSectionPort sections = mock(MaterialSectionPort.class);
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);
  private CourseMaterialListener listener;

  @BeforeEach
  void setUp() {
    listener = new CourseMaterialListener(ingestion,
        new RagMaterialRetirementService(mock(RagDocumentRepository.class), mock(RagIngestionJobRepository.class),
            mock(RagVersionActivationService.class)),
        new InboundEventGate(consumed, ownership, new OrganizationScopeContext("on")),
        deadLetters, new ObjectMapper(), new RagSourceProperties(true, false, false), sections);
    when(consumed.tryReserve(any(), any(), any(), any())).thenReturn(true);
    when(ingestion.enqueue(any(), any())).thenReturn(Optional.empty());
    when(ownership.claim(any(), any())).thenReturn(TestOrganization.ID);
  }

  private static String envelope(String payload) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\",\"event_type\":\"COURSE_MATERIAL_PUBLISHED\","
        + "\"event_version\":1,\"timestamp\":\"2026-10-22T11:00:00Z\",\"producer\":\"tema-02-courses-service\","
        + "\"payload\":" + payload + "}";
  }

  private static String file(UUID cohort, UUID material, String sectionField) {
    return "{\"material_id\":\"" + material + "\",\"version\":1,"
        + "\"object\":{\"bucket\":\"course-materials\",\"key\":\"cohorts/" + cohort + "/a.pdf\","
        + "\"uri\":\"https://storage.internal/a.pdf?sig=1\"},"
        + "\"content_hash\":{\"algorithm\":\"SHA-256\",\"value\":\"" + HASH + "\"},"
        + "\"size_bytes\":2048,\"media_type\":\"application/pdf\",\"file_name\":\"a.pdf\","
        + "\"course_cohort_id\":\"" + cohort + "\"," + sectionField
        + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\",\"owner_service\":\"courses-service\"},"
        + "\"published_at\":\"2026-10-22T10:00:00Z\"}";
  }

  private static Map<String, Object> headers() {
    return Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, "req-1");
  }

  @Test
  void aPublishedFileKeepsItsSection() {
    UUID cohort = UUID.randomUUID();
    UUID material = UUID.randomUUID();
    UUID section = UUID.randomUUID();

    listener.onMessage(envelope(file(cohort, material, "\"course_section_id\":\"" + section + "\",")),
        cohort.toString(), headers());

    // Sin unidad en el evento: la ubicación es completa y la unidad queda vacía.
    verify(sections).putPlacement(cohort, material.toString(), new MaterialPlacement(section, null, null));
    verify(sections, never()).put(any(), any(), any());
  }

  @Test
  void aNullSectionIsCohortMaterialAndAMissingOneStaysUnknown() {
    UUID cohort = UUID.randomUUID();
    UUID cohortMaterial = UUID.randomUUID();
    UUID unknown = UUID.randomUUID();

    listener.onMessage(envelope(file(cohort, cohortMaterial, "\"course_section_id\":null,")), "k", headers());
    listener.onMessage(envelope(file(cohort, unknown, "")), "k", headers());

    verify(sections).putPlacement(
        cohort, cohortMaterial.toString(), new MaterialPlacement(null, null, null));
    verify(sections, never()).putPlacement(eq(cohort), eq(unknown.toString()), any());
  }

  @Test
  void anInvalidSectionIsLeftUnknown() {
    UUID cohort = UUID.randomUUID();
    UUID material = UUID.randomUUID();

    listener.onMessage(envelope(file(cohort, material, "\"course_section_id\":\"unidad-1\",")), "k", headers());

    verify(sections, never()).putPlacement(any(), any(), any());
  }

  @Test
  void aPublishedLinkKeepsItsSectionToo() {
    UUID cohort = UUID.randomUUID();
    UUID material = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    String link = "{\"material_id\":\"" + material + "\",\"version\":1,\"source_type\":\"LINK\","
        + "\"url\":\"https://example.org/recursion\",\"course_cohort_id\":\"" + cohort + "\","
        + "\"course_section_id\":\"" + section + "\","
        + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\",\"owner_service\":\"courses-service\"},"
        + "\"published_at\":\"2026-10-22T10:00:00Z\"}";

    listener.onMessage(envelope(link), "k", headers());

    verify(sections).putPlacement(cohort, material.toString(), new MaterialPlacement(section, null, null));
  }

  @Test
  void aPublishedFileKeepsItsUnitAndUnitOrder() {
    UUID cohort = UUID.randomUUID();
    UUID material = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    UUID unit = UUID.randomUUID();

    listener.onMessage(envelope(file(cohort, material, "\"course_section_id\":\"" + section + "\","
        + "\"unit_section_id\":\"" + unit + "\",\"unit_order\":3,")), "k", headers());

    verify(sections).putPlacement(cohort, material.toString(), new MaterialPlacement(section, unit, 3));
    verify(sections, never()).put(any(), any(), any());
  }

  @Test
  void aPublishedLinkKeepsItsUnitOrderWithoutUnitSection() {
    UUID cohort = UUID.randomUUID();
    UUID material = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    String link = "{\"material_id\":\"" + material + "\",\"version\":1,\"source_type\":\"LINK\","
        + "\"url\":\"https://example.org/recursion\",\"course_cohort_id\":\"" + cohort + "\","
        + "\"course_section_id\":\"" + section + "\",\"unit_order\":0,"
        + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\",\"owner_service\":\"courses-service\"},"
        + "\"published_at\":\"2026-10-22T10:00:00Z\"}";

    listener.onMessage(envelope(link), "k", headers());

    verify(sections).putPlacement(cohort, material.toString(), new MaterialPlacement(section, null, 0));
  }

  @ParameterizedTest
  @ValueSource(strings = {"-1", "1.5", "\"dos\"", "null"})
  void anInvalidUnitOrderClearsTheUnitWithoutDeadLetter(String unitOrder) {
    UUID cohort = UUID.randomUUID();
    UUID material = UUID.randomUUID();
    UUID section = UUID.randomUUID();

    listener.onMessage(envelope(file(cohort, material, "\"course_section_id\":\"" + section + "\","
        + "\"unit_section_id\":\"no-uuid\",\"unit_order\":" + unitOrder + ",")), "k", headers());

    verify(sections).putPlacement(cohort, material.toString(), new MaterialPlacement(section, null, null));
    verify(sections, never()).put(any(), any(), any());
    verifyNoInteractions(deadLetters);
  }

  @Test
  void aUnitWithoutSectionFieldIsNotRecorded() {
    UUID cohort = UUID.randomUUID();
    UUID material = UUID.randomUUID();

    listener.onMessage(envelope(file(cohort, material, "\"unit_order\":2,")), "k", headers());

    verify(sections, never()).putPlacement(any(), any(), any());
    verify(sections, never()).put(any(), any(), any());
  }
}
