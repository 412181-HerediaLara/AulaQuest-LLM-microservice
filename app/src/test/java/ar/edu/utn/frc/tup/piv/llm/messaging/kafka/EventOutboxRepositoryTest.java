package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.JdbcTemplate;

class EventOutboxRepositoryTest {

  @Test
  void insertWritesTheEnvelopeAndItsCorrelationToTheOutbox() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    UUID eventId = UUID.randomUUID();
    OffsetDateTime occurredAt = OffsetDateTime.parse("2026-09-19T15:00:00Z");
    var envelope =
        new EventEnvelope(
            eventId, "SCORE_CALCULATED", occurredAt, "tema-07-llm-service", Map.of("attemptId", "a-1"));

    repository.insert(envelope, KafkaTopics.LLM_EVENTS, "k1", "req-1", "tp-1");

    verify(jdbc)
        .update(
            contains("insert into llm.event_outbox"),
            eq(eventId),
            eq(KafkaTopics.LLM_EVENTS),
            eq("k1"),
            eq("SCORE_CALCULATED"),
            eq("tema-07-llm-service"),
            any(Timestamp.class),
            contains("\"attemptId\":\"a-1\""),
            eq("req-1"),
            eq("tp-1"),
            isNull());
  }

  @Test
  void insertWritesTheOrganizationOfTheEnvelope() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    UUID organizationId = UUID.fromString("7f0c1d2e-3b4a-4c5d-8e6f-001122334455");
    var envelope =
        new EventEnvelope(
            UUID.randomUUID(), "MATERIAL_INDEXING_FAILED", OffsetDateTime.now(), "p",
            Map.of("version", 1), organizationId);

    repository.insert(envelope, KafkaTopics.LLM_EVENTS, "m-1", "req-1", "tp-1");

    verify(jdbc)
        .update(
            contains("traceparent, organization_id) values"),
            any(), any(), any(), any(), any(), any(), any(), any(), any(),
            eq(organizationId));
  }

  @Test
  void aPlatformEventHasNoOrganizationAndACourseEventGetsTheOwnerOfItsCourse() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    UUID courseId = UUID.randomUUID();
    UUID organizationId = UUID.fromString("7f0c1d2e-3b4a-4c5d-8e6f-001122334455");
    when(jdbc.queryForObject(
            contains("llm.course_organizations"), eq(UUID.class), eq(courseId.toString())))
        .thenReturn(organizationId);

    assertThat(repository.organizationOfCourse(null)).isNull();
    assertThat(repository.organizationOfCourse(courseId)).isEqualTo(organizationId);
    // An unregistered course has no organization: there is no default to fall back to.
    assertThat(EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL).doesNotContain("coalesce(");
  }

  @Test
  void aCourseEventWithoutAnOwningOrganizationIsRejected() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    UUID courseId = UUID.randomUUID();
    when(jdbc.queryForObject(
            contains("llm.course_organizations"), eq(UUID.class), eq(courseId.toString())))
        .thenReturn(null);

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> repository.organizationOfCourse(courseId))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void missingOrganizationEventIsStoredInDeadLetterWithReplayableEnvelope() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    var envelope = new EventEnvelope(
        UUID.randomUUID(), "SCORE_CALCULATED", OffsetDateTime.now(), "p", Map.of("score", 70));

    repository.deadLetterMissingOrganization(KafkaTopics.LLM_EVENTS, "course-1", envelope);

    verify(jdbc).update(
        contains("insert into llm.event_dead_letter"),
        eq(KafkaTopics.LLM_EVENTS),
        eq("course-1"),
        contains("\"event_id\""),
        eq("MISSING_ORGANIZATION_ID"));
  }

  @Test
  void insertWritesTheNamesOfAnObjectPayloadInSnakeCaseAndLeavesTheMapKeysAlone() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    UUID attemptId = UUID.randomUUID();
    var payload =
        new ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDeferred(
            attemptId, UUID.randomUUID(), UUID.randomUUID(), "MODEL_UNAVAILABLE", "2026-10-12T00:00:00Z");
    var envelope =
        new EventEnvelope(
            UUID.randomUUID(), "SCORE_DEFERRED", OffsetDateTime.parse("2026-10-12T00:00:00Z"), "p", payload);

    repository.insert(envelope, KafkaTopics.LLM_EVENTS, attemptId.toString(), "req-1", "tp-1");

    var json = ArgumentCaptor.forClass(Object.class);
    verify(jdbc).update(anyString(), eq(envelope.eventId()), any(), any(), any(), any(), any(), json.capture(), any(), any(), any());
    assertThat(json.getValue().toString())
        .contains("\"attempt_id\"", "\"course_cohort_id\"", "\"learner_id\"", "\"retry_from\"")
        .doesNotContain("attemptId", "courseCohortId", "retryFrom");
  }

  @Test
  @SuppressWarnings("unchecked")
  void findUnpublishedFiltersRowsExceedingMaxPublishAttempts() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    when(jdbc.query(anyString(), any(RowMapper.class), any(), any()))
        .thenReturn(Collections.emptyList());

    repository.findUnpublished(5);

    ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
    verify(jdbc).query(
        sqlCaptor.capture(),
        any(RowMapper.class),
        eq(EventOutboxRepository.MAX_PUBLISH_ATTEMPTS),
        eq(5));
    assertThat(sqlCaptor.getValue()).contains("attempts < ?");
  }

  @Test
  void aKafkaFailureCapsTheCounterBelowTheMaximumSoTheRowStaysInThePoll() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    UUID eventId = UUID.randomUUID();

    repository.recordAttemptFailure(eventId);

    verify(jdbc)
        .update(
            contains("least(attempts + 1, ?)"),
            eq(EventOutboxRepository.MAX_PUBLISH_ATTEMPTS - 1),
            eq(eventId));
  }

  @Test
  void markCorruptSetsTheCounterToTheMaximumSoTheRowLeavesThePoll() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    UUID eventId = UUID.randomUUID();

    repository.markCorrupt(eventId);

    verify(jdbc)
        .update(
            contains("set attempts = ?"), eq(EventOutboxRepository.MAX_PUBLISH_ATTEMPTS), eq(eventId));
  }

  @Test
  void countStuckCountsUnpublishedRowsAtTheAttemptCap() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());
    when(jdbc.queryForObject(
            contains("published_at is null and attempts >= ?"),
            eq(Integer.class),
            eq(EventOutboxRepository.MAX_PUBLISH_ATTEMPTS)))
        .thenReturn(4);

    assertThat(repository.countStuck()).isEqualTo(4);
  }

  @Test
  void countStuckIsZeroWhenTheDatabaseReturnsNoValue() {
    var jdbc = mock(JdbcTemplate.class);
    var repository = new EventOutboxRepository(jdbc, new ObjectMapper());

    assertThat(repository.countStuck()).isZero();
  }

  @Test
  void insertFailsWhenThePayloadCannotBeSerialized() throws Exception {
    var jdbc = mock(JdbcTemplate.class);
    var failing = mock(ObjectMapper.class);
    // El repositorio deriva su propio serializador con copy(): el doble tiene que devolver el mismo.
    when(failing.copy()).thenReturn(failing);
    when(failing.setPropertyNamingStrategy(any())).thenReturn(failing);
    doThrow(new JsonProcessingException("boom") {}).when(failing).writeValueAsString(any());
    var repository = new EventOutboxRepository(jdbc, failing);
    var envelope =
        new EventEnvelope(
            UUID.randomUUID(),
            "SCORE_CALCULATED",
            OffsetDateTime.now(),
            "tema-07-llm-service",
            Map.of("attemptId", "a-1"));

    assertThatThrownBy(
            () -> repository.insert(envelope, KafkaTopics.LLM_EVENTS, "k1", null, null))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No se pudo serializar el payload del evento");
  }
}
