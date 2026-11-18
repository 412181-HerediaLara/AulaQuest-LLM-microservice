package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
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
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionAvailabilityWindow;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** La ventana de disponibilidad de cada sección llega por
 * {@code COURSE_SECTION_AVAILABILITY_CHANGED} y junto al material publicado
 * (SDD 18). */
class CourseMaterialListenerAvailabilityTest {
  private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final String CHANGED = "COURSE_SECTION_AVAILABILITY_CHANGED";
  private static final String PUBLISHED = "COURSE_MATERIAL_PUBLISHED";
  private static final String FROM = "2026-11-15T10:00:00Z";
  private static final String UNTIL = "2026-11-15T10:02:00Z";
  private static final String HASH = "a".repeat(64);

  private final RagMaterialIngestionService ingestion = mock(RagMaterialIngestionService.class);
  private final KafkaConsumedEventsRepository consumed = mock(KafkaConsumedEventsRepository.class);
  private final DeadLetterPublisher deadLetters = mock(DeadLetterPublisher.class);
  private final MaterialSectionPort sections = mock(MaterialSectionPort.class);
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);
  private final UUID cohort = UUID.randomUUID();
  private final UUID section = UUID.randomUUID();
  private CourseMaterialListener listener;

  @BeforeEach
  void setUp() {
    listener = listener(sections);
    when(consumed.tryReserve(any(), any(), any(), any())).thenReturn(true);
    when(ingestion.enqueue(any(), any())).thenReturn(Optional.empty());
    when(ownership.claim(any(), any())).thenReturn(TestOrganization.ID);
    when(sections.saveAvailability(any())).thenReturn(true);
    when(sections.seedAvailability(any())).thenReturn(true);
  }

  private CourseMaterialListener listener(MaterialSectionPort port) {
    return new CourseMaterialListener(ingestion,
        new RagMaterialRetirementService(mock(RagDocumentRepository.class), mock(RagIngestionJobRepository.class),
            mock(RagVersionActivationService.class)),
        new InboundEventGate(consumed, ownership, new OrganizationScopeContext()),
        deadLetters, new ObjectMapper(), new RagSourceProperties(true, false, false), port);
  }

  private static String envelope(String eventType, String payload) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\",\"event_type\":\"" + eventType + "\","
        + "\"event_version\":1,\"timestamp\":\"2026-11-15T09:00:00Z\",\"producer\":\"tema-02-courses-service\","
        + "\"payload\":" + payload + "}";
  }

  private String changed(String windowFields) {
    return envelope(CHANGED, "{\"course_cohort_id\":\"" + cohort + "\",\"section_id\":\"" + section + "\","
        + windowFields + "\"changed_at\":\"2026-11-15T09:00:00Z\"}");
  }

  private String published(String extraFields) {
    return envelope(PUBLISHED, "{\"material_id\":\"" + UUID.randomUUID() + "\",\"version\":1,"
        + "\"object\":{\"bucket\":\"course-materials\",\"key\":\"cohorts/" + cohort + "/a.pdf\","
        + "\"uri\":\"https://storage.internal/a.pdf?sig=1\"},"
        + "\"content_hash\":{\"algorithm\":\"SHA-256\",\"value\":\"" + HASH + "\"},"
        + "\"size_bytes\":2048,\"media_type\":\"application/pdf\",\"file_name\":\"a.pdf\","
        + "\"course_cohort_id\":\"" + cohort + "\"," + extraFields
        + "\"ownership\":{\"uploaded_by\":\"" + UUID.randomUUID() + "\",\"owner_service\":\"courses-service\"},"
        + "\"published_at\":\"2026-11-15T08:00:00Z\"}");
  }

  private static Map<String, Object> headers() {
    return Map.of(IdentityHeaders.TRACEPARENT, TRACEPARENT, IdentityHeaders.REQUEST_ID, "req-1");
  }

  private SectionAvailabilityWindow saved() {
    ArgumentCaptor<SectionAvailabilityWindow> window = ArgumentCaptor.forClass(SectionAvailabilityWindow.class);
    verify(sections).saveAvailability(window.capture());
    return window.getValue();
  }

  private SectionAvailabilityWindow seeded() {
    ArgumentCaptor<SectionAvailabilityWindow> window = ArgumentCaptor.forClass(SectionAvailabilityWindow.class);
    verify(sections).seedAvailability(window.capture());
    return window.getValue();
  }

  @Test
  void aChangedWindowIsSavedWithTheInstantOfTheChange() {
    listener.onMessage(
        changed("\"available_from\":\"" + FROM + "\",\"available_until\":\"" + UNTIL + "\","), cohort.toString(),
        headers());

    assertThat(saved()).isEqualTo(new SectionAvailabilityWindow(
        cohort, section, Instant.parse(FROM), Instant.parse(UNTIL), Instant.parse("2026-11-15T09:00:00Z")));
    verifyNoInteractions(deadLetters, ingestion);
    verify(consumed).tryReserve(any(), eq(KafkaTopics.COURSES_EVENTS), eq(CHANGED), any());
  }

  @Test
  void aWindowWithOnlyOneEndIsSavedOpenOnTheOtherSide() {
    listener.onMessage(changed("\"available_from\":null,\"available_until\":\"" + UNTIL + "\","),
        cohort.toString(), headers());

    SectionAvailabilityWindow window = saved();
    assertThat(window.availableFrom()).isNull();
    assertThat(window.availableUntil()).isEqualTo(Instant.parse(UNTIL));
  }

  @Test
  void bothEndsNullOrAbsentRemoveTheWindow() {
    listener.onMessage(changed("\"available_from\":null,\"available_until\":null,"), cohort.toString(), headers());
    assertThat(saved()).extracting(SectionAvailabilityWindow::availableFrom, SectionAvailabilityWindow::availableUntil).containsOnlyNulls();

    MaterialSectionPort other = mock(MaterialSectionPort.class);
    listener(other).onMessage(changed(""), cohort.toString(), headers());
    ArgumentCaptor<SectionAvailabilityWindow> window = ArgumentCaptor.forClass(SectionAvailabilityWindow.class);
    verify(other).saveAvailability(window.capture());
    assertThat(window.getValue()).extracting(SectionAvailabilityWindow::availableFrom, SectionAvailabilityWindow::availableUntil).containsOnlyNulls();
    verifyNoInteractions(deadLetters);
  }

  @Test
  void aDuplicateEventIsIgnoredWithoutSavingAgain() {
    when(consumed.tryReserve(any(), any(), any(), any())).thenReturn(false);

    listener.onMessage(changed("\"available_until\":\"" + UNTIL + "\","), cohort.toString(), headers());

    verify(sections, never()).saveAvailability(any());
    verifyNoInteractions(deadLetters);
  }

  @Test
  void anOutOfOrderEventThatTheStoreDiscardsIsNotAnError() {
    when(sections.saveAvailability(any())).thenReturn(false);

    listener.onMessage(changed("\"available_until\":\"" + UNTIL + "\","), cohort.toString(), headers());

    verify(sections).saveAvailability(any());
    verifyNoInteractions(deadLetters);
  }

  @Test
  void aSectionWithoutIndexedMaterialIsSavedAnyway() {
    // llm no conoce las secciones de antemano: la ventana puede llegar antes que su material.
    listener.onMessage(changed("\"available_from\":\"" + FROM + "\","), cohort.toString(), headers());

    assertThat(saved().sectionId()).isEqualTo(section);
    verify(sections, never()).putPlacement(any(), any(), any());
  }

  @Test
  void missingOrInvalidRequiredFieldsGoToDeadLetter() {
    String noSection = envelope(CHANGED,
        "{\"course_cohort_id\":\"" + cohort + "\",\"changed_at\":\"2026-11-15T09:00:00Z\"}");
    String badSection = envelope(CHANGED, "{\"course_cohort_id\":\"" + cohort
        + "\",\"section_id\":\"no-es-uuid\",\"changed_at\":\"2026-11-15T09:00:00Z\"}");
    String noChangedAt = envelope(CHANGED,
        "{\"course_cohort_id\":\"" + cohort + "\",\"section_id\":\"" + section + "\"}");
    String localChangedAt = envelope(CHANGED, "{\"course_cohort_id\":\"" + cohort + "\",\"section_id\":\""
        + section + "\",\"changed_at\":\"2026-11-15T09:00:00-03:00\"}");
    String badChangedAt = envelope(CHANGED, "{\"course_cohort_id\":\"" + cohort + "\",\"section_id\":\""
        + section + "\",\"changed_at\":\"ayerZ\"}");

    for (String invalid : new String[] {noSection, badSection, noChangedAt, localChangedAt, badChangedAt}) {
      listener.onMessage(invalid, cohort.toString(), headers());
    }

    verify(deadLetters, org.mockito.Mockito.times(5)).send(
        eq(KafkaTopics.COURSES_EVENTS), eq(cohort.toString()), any(),
        startsWith(SectionAvailabilityRecorder.MISSING_FIELDS));
    verify(ingestion, org.mockito.Mockito.times(5)).recordEventRejection("invalid_section_availability");
    verify(sections, never()).saveAvailability(any());
  }

  @Test
  void aChangeWithoutAValidCohortGoesToDeadLetter() {
    String noCohort = envelope(CHANGED,
        "{\"section_id\":\"" + section + "\",\"changed_at\":\"2026-11-15T09:00:00Z\"}");

    listener.onMessage(noCohort, cohort.toString(), headers());

    verify(deadLetters).send(any(), any(), any(), startsWith(SectionAvailabilityRecorder.MISSING_FIELDS));
    verify(sections, never()).saveAvailability(any());
  }

  @Test
  void anInvalidOrInvertedWindowGoesToDeadLetter() {
    listener.onMessage(changed("\"available_from\":\"mañana\","), cohort.toString(), headers());
    listener.onMessage(changed("\"available_until\":\"2026-11-15T10:02:00\","), cohort.toString(), headers());
    listener.onMessage(changed("\"available_from\":\"" + UNTIL + "\",\"available_until\":\"" + FROM + "\","),
        cohort.toString(), headers());

    verify(deadLetters, org.mockito.Mockito.times(3)).send(
        eq(KafkaTopics.COURSES_EVENTS), any(), contains(CHANGED), eq(SectionAvailabilityRecorder.INVALID_WINDOW));
    verify(sections, never()).saveAvailability(any());
  }

  @Test
  void aPublishedMaterialOnlySeedsTheWindowOfItsSectionAndNeverReplacesAChange() {
    listener.onMessage(published("\"course_section_id\":\"" + section + "\",\"available_from\":\"" + FROM
        + "\",\"available_until\":\"" + UNTIL + "\","), cohort.toString(), headers());

    assertThat(seeded()).extracting(SectionAvailabilityWindow::availableFrom, SectionAvailabilityWindow::availableUntil)
        .containsExactly(Instant.parse(FROM), Instant.parse(UNTIL));
    verify(sections, never()).saveAvailability(any());
    verify(ingestion).enqueue(eq(cohort), any());
    verifyNoInteractions(deadLetters);
  }

  @Test
  void aPublishedMaterialOfASectionThatAlreadyHasAWindowIsStillIngested() {
    when(sections.seedAvailability(any())).thenReturn(false);

    listener.onMessage(published("\"course_section_id\":\"" + section + "\",\"available_until\":\"" + UNTIL
        + "\","), cohort.toString(), headers());

    verify(sections).seedAvailability(any());
    verify(ingestion).enqueue(eq(cohort), any());
    verifyNoInteractions(deadLetters);
  }

  @Test
  void aPublishedMaterialWithoutWindowOrWithoutSectionNeverTouchesTheStoredWindow() {
    listener.onMessage(published("\"course_section_id\":\"" + section + "\","), cohort.toString(), headers());
    listener.onMessage(published("\"available_until\":\"" + UNTIL + "\","), cohort.toString(), headers());
    listener.onMessage(published("\"course_section_id\":null,\"available_until\":\"" + UNTIL + "\","),
        cohort.toString(), headers());

    verify(sections, never()).saveAvailability(any());
    verify(sections, never()).seedAvailability(any());
    verify(ingestion, org.mockito.Mockito.times(3)).enqueue(eq(cohort), any());
    verify(ingestion, never()).recordIgnoredSectionWindow();
  }

  @Test
  void anInvalidWindowInAPublishedMaterialIsCountedAndTheMaterialIsStillIngested() {
    listener.onMessage(published("\"course_section_id\":\"" + section + "\",\"available_from\":\"" + UNTIL
        + "\",\"available_until\":\"" + FROM + "\","), cohort.toString(), headers());
    listener.onMessage(published("\"course_section_id\":\"" + section + "\",\"available_until\":\"pronto\","),
        cohort.toString(), headers());

    verify(sections, never()).seedAvailability(any());
    verify(ingestion, org.mockito.Mockito.times(2)).enqueue(eq(cohort), any());
    verify(ingestion, org.mockito.Mockito.times(2)).recordIgnoredSectionWindow();
    verifyNoInteractions(deadLetters);
  }

  @Test
  void aStoreFailureWhileSavingTheWindowOfAPublishedMaterialStopsTheWholeMessage() {
    // En Postgres el error deja la transacción del listener abortada: ingerir
    // igual fallaría en el siguiente insert. El fallo sube al error handler.
    org.springframework.dao.DataAccessResourceFailureException storeFailure =
        new org.springframework.dao.DataAccessResourceFailureException("sin organización");
    when(sections.seedAvailability(any())).thenThrow(storeFailure);
    String message = published("\"course_section_id\":\"" + section + "\",\"available_from\":\"" + FROM
        + "\",\"available_until\":\"" + UNTIL + "\",");

    assertThatThrownBy(
            () -> listener.onMessage(message, cohort.toString(), headers()))
        .isSameAs(storeFailure);

    verify(ingestion, never()).enqueue(any(), any());
    verifyNoInteractions(deadLetters);
  }

  @Test
  void withoutAStoreTheEventsAreAcceptedAndNothingIsSaved() {
    CourseMaterialListener withoutStore = listener(null);

    withoutStore.onMessage(changed("\"available_until\":\"" + UNTIL + "\","), cohort.toString(), headers());
    withoutStore.onMessage(published("\"course_section_id\":\"" + section + "\",\"available_until\":\"" + UNTIL
        + "\","), cohort.toString(), headers());

    verifyNoInteractions(deadLetters, sections);
  }
}
