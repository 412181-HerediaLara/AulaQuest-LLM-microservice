package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

class PracticeAttemptClosedListenerTest {
  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
  private static final String REQUEST_ID = "req-attempt-1";
  private static final String TIMESTAMP = "\"2026-09-20T15:00:00Z\"";
  private static final String PRODUCER = "\"tema-05-practice-service\"";
  private static final String REJECTED = AttemptClosedRejectionNotifier.ATTEMPT_CLOSED_REJECTED;

  private final UUID eventId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();
  private final UUID challengeId = UUID.randomUUID();

  private final KafkaConsumedEventsRepository consumed = mock(KafkaConsumedEventsRepository.class);
  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final AttemptEvaluationService evaluation = mock(AttemptEvaluationService.class);
  private final EvaluationAvailabilityService availability =
      mock(EvaluationAvailabilityService.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);
  private final CourseOrganizationRegistry courseOrganizations =
      mock(CourseOrganizationRegistry.class);
  private final OrganizationScopeContext scope = new OrganizationScopeContext();
  private final PracticeAttemptClosedListener listener;

  PracticeAttemptClosedListenerTest() throws SQLException {
    DataSource dataSource = mock(DataSource.class);
    Connection connection = mock(Connection.class);
    when(dataSource.getConnection()).thenReturn(connection);
    when(connection.setSavepoint()).thenReturn(mock(Savepoint.class));
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    when(courseOrganizations.find(cohortId)).thenReturn(Optional.of(TestOrganization.ID));
    listener =
        new PracticeAttemptClosedListener(
            new InboundEventGate(consumed, ownership, scope),
            new AttemptClosedRejectionNotifier(deadLetter, events, courseOrganizations),
            evaluation,
            availability,
            new ObjectMapper(),
            new AttemptEvaluationGuard(), manager);
    when(ownership.claim(any(), any())).thenReturn(TestOrganization.ID);
  }

  @Test
  void aClosedAttemptIsEvaluatedOnceWithTheFieldsOfTheContract() {
    when(consumed.tryReserve(
            eq(eventId),
            eq(KafkaTopics.LLM_EVENTS),
            eq("ATTEMPT_CLOSED"),
            eq(PracticeAttemptClosedListener.CONSUMER_GROUP)))
        .thenReturn(true);

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    var attempt = ArgumentCaptor.forClass(ClosedAttempt.class);
    verify(evaluation).evaluate(attempt.capture());
    assertThat(attempt.getValue().attemptId()).isEqualTo(attemptId);
    assertThat(attempt.getValue().courseCohortId()).isEqualTo(cohortId);
    assertThat(attempt.getValue().learnerId()).isEqualTo(learnerId);
    assertThat(attempt.getValue().challengeId()).isEqualTo(challengeId);
    assertThat(attempt.getValue().transcript()).hasSize(1);
    // El cierre del intento es el timestamp del sobre: de ahí se cuenta el plazo de la nota en revisión.
    assertThat(attempt.getValue().closedAt()).isEqualTo(java.time.Instant.parse("2026-09-20T15:00:00Z"));
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
    verify(events, never()).enqueueForCourse(anyString(), anyString(), eq(REJECTED), any(), any());
  }

  @Test
  void aClosedAttemptIsEvaluatedInsideTheOrganizationOfTheEvent() {
    when(consumed.tryReserve(
            eq(eventId),
            eq(KafkaTopics.LLM_EVENTS),
            eq("ATTEMPT_CLOSED"),
            eq(PracticeAttemptClosedListener.CONSUMER_GROUP)))
        .thenReturn(true);
    doAnswer(invocation -> {
      assertThat(scope.requireOrganizationId()).isEqualTo(TestOrganization.ID);
      return null;
    }).when(evaluation).evaluate(any());

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    verify(evaluation).evaluate(any());
    assertThat(scope.organizationId()).isEmpty();
  }

  @Test
  void aClosedAttemptWithoutOrganizationWhenCourseHasNoOwnerIsDeadLetteredWithoutOutboxNotification() {
    when(courseOrganizations.find(cohortId)).thenReturn(Optional.empty());
    org.mockito.Mockito.doThrow(new EventCourseOwnership.MissingOrganizationException("none"))
        .when(ownership).claim(any(), eq(cohortId));

    receive(attemptClosedWithoutOrganization());

    verify(evaluation, never()).evaluate(any());
    verify(deadLetter).sendRedacted(eq(KafkaTopics.LLM_EVENTS), any(), anyString(), anyString());
    verify(events, never()).enqueueForCourse(anyString(), anyString(), eq(REJECTED), any(), any());
  }

  @Test
  void aClosedAttemptWithoutOrganizationWhenCourseHasOwnerIsAnnounced() {
    when(courseOrganizations.find(cohortId)).thenReturn(Optional.of(TestOrganization.ID));
    doThrow(new EventCourseOwnership.MissingOrganizationException("none"))
        .when(ownership).claim(any(), eq(cohortId));

    receive(attemptClosedWithoutOrganization());

    verify(evaluation, never()).evaluate(any());
    verify(deadLetter).sendRedacted(eq(KafkaTopics.LLM_EVENTS), any(), anyString(), anyString());
    AttemptClosedRejected rejected =
        announced(AttemptClosedRejection.INVALID_PAYLOAD, attemptId.toString());
    assertThat(rejected.attemptId()).isEqualTo(attemptId);
  }

  @Test
  void malformedJsonIsDeadLetteredAndAnnouncedWithoutIds() {
    receive("no es json {");

    verify(deadLetter)
        .sendRedacted(KafkaTopics.LLM_EVENTS, "key", "no es json {", "JSON malformado");
    AttemptClosedRejected rejected = announced(AttemptClosedRejection.MALFORMED_JSON, null);
    assertThat(rejected.attemptId()).isNull();
    assertThat(rejected.courseCohortId()).isNull();
    assertThat(rejected.originalEventId()).isNull();
  }

  @Test
  void anEventWithoutEventIdIsAnnouncedWithTheAttemptItCouldRead() {
    receive("{\"event_type\":\"ATTEMPT_CLOSED\",\"payload\":" + validPayload() + "}");

    verify(deadLetter)
        .sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), eq("Evento sin event_id"));
    AttemptClosedRejected rejected =
        announced(AttemptClosedRejection.INVALID_EVENT_ID, attemptId.toString());
    assertThat(rejected.attemptId()).isEqualTo(attemptId);
    assertThat(rejected.courseCohortId()).isEqualTo(cohortId);
    assertThat(rejected.originalEventId()).isNull();
  }

  @Test
  void eachInvalidEnvelopeIsAnnouncedWithItsStableCodeAndStillDeadLettered() {
    receive(envelope("2", TIMESTAMP, PRODUCER));
    receive(envelope("1", "\"ayer\"", PRODUCER));
    receive(envelope("1", TIMESTAMP, "\"practice-service\""));
    listener.onMessage(
        attemptClosed("ATTEMPT_CLOSED", validPayload()), "key", headers(null, REQUEST_ID));
    listener.onMessage(
        attemptClosed("ATTEMPT_CLOSED", validPayload()), "key", headers(TRACEPARENT, null));

    var payloads = ArgumentCaptor.forClass(Object.class);
    verify(events, times(5))
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS), eq(attemptId.toString()), eq(REJECTED), payloads.capture(), any());
    assertThat(payloads.getAllValues())
        .extracting(payload -> ((AttemptClosedRejected) payload).reasonCode())
        .containsExactly(
            "INVALID_EVENT_VERSION",
            "INVALID_TIMESTAMP",
            "INVALID_PRODUCER",
            "INVALID_TRACEPARENT",
            "INVALID_REQUEST_ID");
    assertThat(payloads.getAllValues())
        .allSatisfy(
            payload -> assertThat(((AttemptClosedRejected) payload).originalEventId())
                .isEqualTo(eventId));
    verify(deadLetter, times(5))
        .sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), anyString());
  }

  @Test
  void anInvalidPayloadIsAnnouncedOnceEvenIfTheBusDeliversItTwice() {
    when(consumed.wasConsumed(eventId)).thenReturn(false, true);
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString()))
        .thenReturn(true)
        .thenReturn(false);

    receive(attemptClosed("ATTEMPT_CLOSED", "{}"));
    receive(attemptClosed("ATTEMPT_CLOSED", "{}"));

    verify(deadLetter, times(1))
        .sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), anyString());
    AttemptClosedRejected rejected =
        announced(AttemptClosedRejection.INVALID_PAYLOAD, eventId.toString());
    assertThat(rejected.attemptId()).isNull();
    assertThat(rejected.originalEventId()).isEqualTo(eventId);
  }

  @Test
  void aDuplicatedValidEventAnnouncesNoRejection() {
    when(consumed.wasConsumed(eventId)).thenReturn(true);

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    verify(events, never()).enqueueForCourse(anyString(), anyString(), anyString(), any(), any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

  @Test
  void anUnownedCourseCannotProduceAnAttemptRejectionEvent() {
    when(ownership.claim(any(), any()))
        .thenThrow(new EventCourseOwnership.MissingOrganizationException("course has no owner"));
    when(courseOrganizations.find(cohortId)).thenReturn(Optional.empty());
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    when(availability.queueWhenUnavailable(eq(attemptId), eq(challengeId), eq(eventId)))
        .thenThrow(new CalibrationNotAssignedException(challengeId));

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    verify(events, never()).enqueueForCourse(anyString(), anyString(), anyString(), any(), any());
    verify(deadLetter).sendRedacted(anyString(), any(), anyString(), anyString());
    verify(availability, never()).queueWhenUnavailable(any(), any(), any());
  }

  @Test
  void aChallengeWithoutCalibrationIsAnnouncedWithoutTheChallengeOrTheTranscript() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    when(availability.queueWhenUnavailable(eq(attemptId), eq(challengeId), eq(eventId)))
        .thenThrow(new CalibrationNotAssignedException(challengeId));

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    AttemptClosedRejected rejected =
        announced(AttemptClosedRejection.CALIBRATION_NOT_ASSIGNED, attemptId.toString());
    assertThat(rejected.attemptId()).isEqualTo(attemptId);
    assertThat(rejected.reason())
        .doesNotContain(challengeId.toString())
        .doesNotContain("student");
  }

  /** Verifica que se encoló un único rechazo con ese motivo y esa key. */
  private AttemptClosedRejected announced(AttemptClosedRejection code, String expectedKey) {
    var key = ArgumentCaptor.forClass(String.class);
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), key.capture(), eq(REJECTED), payload.capture(), any());
    if (expectedKey != null) {
      assertThat(key.getValue()).isEqualTo(expectedKey);
    } else {
      assertThat(UUID.fromString(key.getValue())).isNotNull();
    }
    AttemptClosedRejected rejected = (AttemptClosedRejected) payload.getValue();
    assertThat(rejected.reasonCode()).isEqualTo(code.name());
    assertThat(rejected.reason()).isEqualTo(code.reason());
    return rejected;
  }

  @Test
  void theEvaluationRunsWithTheIncomingCorrelationInTheMdcAndItIsClearedAfterwards() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    Map<String, String> duringEvaluation = new HashMap<>();
    doAnswer(
            invocation -> {
              duringEvaluation.put("requestId", MDC.get("requestId"));
              duringEvaluation.put("traceparent", MDC.get("traceparent"));
              return null;
            })
        .when(evaluation)
        .evaluate(any());

    // Headers crudos, como los entrega Kafka a un productor que no es Spring.
    listener.onMessage(
        attemptClosed("ATTEMPT_CLOSED", validPayload()),
        "key",
        headers(
            TRACEPARENT.getBytes(StandardCharsets.UTF_8),
            REQUEST_ID.getBytes(StandardCharsets.UTF_8)));

    assertThat(duringEvaluation)
        .containsEntry("requestId", REQUEST_ID)
        .containsEntry("traceparent", TRACEPARENT);
    assertThat(MDC.get("requestId")).isNull();
    assertThat(MDC.get("traceparent")).isNull();
  }

  @Test
  void aDuplicatedEventIsNotEvaluatedAgain() {
    when(consumed.wasConsumed(eventId)).thenReturn(true);

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    verify(evaluation, never()).evaluate(any());
  }

  @Test
  void otherEventTypesOnTheSameTopicAreIgnoredWithoutReservingOrDeadLettering() {
    receive(attemptClosed("SCORE_CALCULATED", "{}"));
    listener.onMessage("{\"event_type\":\"MESSAGE_UNBLOCKED\"}", "key", Map.of());

    verify(consumed, never()).tryReserve(any(), anyString(), anyString(), anyString());
    verify(evaluation, never()).evaluate(any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
    verify(events, never()).enqueueForCourse(anyString(), anyString(), anyString(), any(), any());
  }

  @Test
  void ourOwnRejectionEventOnTheTopicIsIgnoredSoItNeverLoops() {
    receive(attemptClosed(REJECTED, "{\"reason_code\":\"INVALID_PAYLOAD\"}"));

    verify(consumed, never()).tryReserve(any(), anyString(), anyString(), anyString());
    verify(events, never()).enqueueForCourse(anyString(), anyString(), anyString(), any(), any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

  @Test
  void anAttemptClosedWithoutTheContractFieldsGoesToDeadLetterInsteadOfBeingEvaluated() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);

    receive(attemptClosed("ATTEMPT_CLOSED", "{}"));

    verify(evaluation, never()).evaluate(any());
    verify(deadLetter).sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), anyString());
  }

  @Test
  void aPayloadWithANonUuidIdOrANonArrayTranscriptGoesToDeadLetter() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);

    receive(
        attemptClosed("ATTEMPT_CLOSED", validPayload().replace(attemptId.toString(), "no-es-uuid")));
    receive(
        attemptClosed(
            "ATTEMPT_CLOSED", validPayload().replace("[{\"role\":\"student\"}]", "\"texto\"")));

    verify(evaluation, never()).evaluate(any());
    verify(deadLetter, times(2))
        .sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), anyString());
  }

  @ParameterizedTest
  @ValueSource(strings = {"course_cohort_id", "learner_id"})
  void anAttemptClosedWithoutCourseOrLearnerIsRejectedWithoutCallingTheModelOrLeakingTheTranscript(
      String missingField) {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    String value = "course_cohort_id".equals(missingField) ? cohortId.toString() : learnerId.toString();
    String payload =
        validPayload()
            .replace("\"" + missingField + "\":\"" + value + "\",", "")
            .replace("[{\"role\":\"student\"}]", "[{\"content\":\"texto-secreto-del-alumno\"}]");

    receive(attemptClosed("ATTEMPT_CLOSED", payload));

    var reason = ArgumentCaptor.forClass(String.class);
    verify(deadLetter)
        .sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), reason.capture());
    assertThat(reason.getValue()).doesNotContain("texto-secreto-del-alumno");
    verify(evaluation, never()).evaluate(any());
    verify(availability, never()).queueWhenUnavailable(any(), any(), any());
  }

  @Test
  void malformedEventsStillGoToDeadLetterBeforeReservingAnything() {
    receive("no es json {");
    receive("{\"noEventId\":true}");
    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()).replace(eventId.toString(), "no-uuid"));

    verify(deadLetter).sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(),
        eq("Evento sin event_id"));
    verify(deadLetter).sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(),
        eq("event_id no es un UUID válido"));
    verify(deadLetter, times(3))
        .sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), anyString());
    verify(consumed, never()).tryReserve(any(), anyString(), anyString(), anyString());
    verify(evaluation, never()).evaluate(any());
  }

  @Test
  void anEventWithoutEventVersionOneGoesToDeadLetterBeforeReservingAnything() {
    receive(envelope(null, TIMESTAMP, PRODUCER));
    receive(envelope("\"1\"", TIMESTAMP, PRODUCER));
    receive(envelope("0", TIMESTAMP, PRODUCER));
    receive(envelope("2", TIMESTAMP, PRODUCER));
    receive(envelope("1.5", TIMESTAMP, PRODUCER));

    assertRejectedWithoutReserving(5, "event_version ausente o distinto de 1");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "", // ausente
        "1790541463", // Instant numérico de un serializador por defecto
        "\"2026-09-20T15:00:00-03:00\"", // no es UTC
        "\"2026-09-20 15:00:00Z\"", // no es ISO-8601
        "\"ayer\""
      })
  void anInvalidTimestampGoesToDeadLetterBeforeReservingAnything(String timestamp) {
    receive(envelope("1", timestamp.isEmpty() ? null : timestamp, PRODUCER));

    assertRejectedWithoutReserving(1, "timestamp ausente o no es texto ISO-8601 UTC");
  }

  @Test
  void aTimestampWithFractionalSecondsInUtcIsAccepted() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);

    receive(envelope("1", "\"2026-09-20T15:00:00.123456Z\"", PRODUCER));

    verify(evaluation).evaluate(any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "\"practice-service\"", "\"tema-5-practice\"", "\"Tema-05-X\"", "5"})
  void aProducerOutsideTheTemaServiceNamingGoesToDeadLetter(String producer) {
    receive(envelope("1", TIMESTAMP, producer.isEmpty() ? null : producer));

    assertRejectedWithoutReserving(1, "producer ausente o no sigue tema-XX-service-name");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "4bf92f3577b34da6a3ce929d0e0e4736", // solo el trace-id
        "00-4BF92F3577B34DA6A3CE929D0E0E4736-00F067AA0BA902B7-01", // mayúsculas
        "ff-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01", // versión inválida
        "00-00000000000000000000000000000000-00f067aa0ba902b7-01", // trace-id nulo
        "00-4bf92f3577b34da6a3ce929d0e0e4736-0000000000000000-01" // parent-id nulo
      })
  void anInvalidOrMissingTraceparentGoesToDeadLetter(String traceparent) {
    listener.onMessage(
        attemptClosed("ATTEMPT_CLOSED", validPayload()),
        "key",
        headers(traceparent.isEmpty() ? null : traceparent, REQUEST_ID));

    assertRejectedWithoutReserving(
        1, "header traceparent ausente o no es un W3C Trace Context válido");
  }

  @ParameterizedTest
  @ValueSource(ints = {0, 1, 201})
  void aMissingBlankOrTooLongRequestIdGoesToDeadLetter(int kind) {
    String requestId =
        switch (kind) {
          case 0 -> null;
          case 1 -> "   ";
          default -> "x".repeat(kind);
        };

    listener.onMessage(
        attemptClosed("ATTEMPT_CLOSED", validPayload()), "key", headers(TRACEPARENT, requestId));

    assertRejectedWithoutReserving(
        1, "header X-Request-Id ausente, vacío o de más de 200 caracteres,"
            + " o con caracteres de control o separadores de línea");
  }

  @ParameterizedTest
  @ValueSource(strings = {"intento/123", "curso:123", "req 1", "ana@alumno.edu", "petición-1"})
  void printableRequestIdsEvaluateTheAttemptWithTheirOriginalCorrelation(String requestId) {
    when(consumed.tryReserve(any(), anyString(), anyString(), anyString())).thenReturn(true);
    doAnswer(invocation -> {
      assertThat(MDC.get("requestId")).isEqualTo(requestId);
      return null;
    }).when(evaluation).evaluate(any());

    listener.onMessage(attemptClosed("ATTEMPT_CLOSED", validPayload()), "key",
        headers(TRACEPARENT, requestId));

    verify(evaluation).evaluate(any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
    assertThat(MDC.get("requestId")).isNull();
  }

  private void assertRejectedWithoutReserving(int times, String reason) {
    verify(deadLetter, times(times))
        .sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), eq(reason));
    verify(consumed, never()).tryReserve(any(), anyString(), anyString(), anyString());
    verify(evaluation, never()).evaluate(any());
  }

  /** Recibe el evento con headers de correlación válidos. */
  @Test
  void contradictoryOrganizationIsDeadLetteredBeforeReservingOrEvaluating() {
    Map<String, Object> received = headers(TRACEPARENT, REQUEST_ID);
    received.put(EventEnvelope.ORGANIZATION_FIELD, UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));

    listener.onMessage(attemptClosed("ATTEMPT_CLOSED", validPayload()), "key", received);

    verify(deadLetter).sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(),
        org.mockito.ArgumentMatchers.contains("organization_id"));
    verify(consumed, never()).tryReserve(any(), any(), any(), any());
    verify(ownership, never()).claim(any(), any());
    verify(evaluation, never()).evaluate(any());
  }

  @Test
  void matchingOrganizationTransportIsEvaluated() {
    when(consumed.tryReserve(any(), any(), any(), any())).thenReturn(true);
    Map<String, Object> received = headers(TRACEPARENT, REQUEST_ID);
    received.put(EventEnvelope.ORGANIZATION_FIELD, TestOrganization.ID.toString().getBytes(StandardCharsets.UTF_8));

    listener.onMessage(attemptClosed("ATTEMPT_CLOSED", validPayload()), "key", received);

    verify(evaluation).evaluate(any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

  private void receive(String rawValue) {
    listener.onMessage(rawValue, "key", headers(TRACEPARENT, REQUEST_ID));
  }

  /** Headers como los entrega el mapper; un valor null es un header ausente. */
  private static Map<String, Object> headers(Object traceparent, Object requestId) {
    Map<String, Object> headers = new HashMap<>();
    if (traceparent != null) {
      headers.put("traceparent", traceparent);
    }
    if (requestId != null) {
      headers.put("X-Request-Id", requestId);
    }
    return headers;
  }

  private String attemptClosed(String eventType, String payload) {
    return envelope(eventType, "1", TIMESTAMP, PRODUCER, payload);
  }

  private String attemptClosedWithoutOrganization() {
    return attemptClosed("ATTEMPT_CLOSED", validPayload())
        .replace("\"organization_id\":\"" + TestOrganization.ID + "\",", "");
  }

  private String envelope(String eventVersion, String timestamp, String producer) {
    return envelope("ATTEMPT_CLOSED", eventVersion, timestamp, producer, validPayload());
  }

  private String envelope(
      String eventType, String eventVersion, String timestamp, String producer, String payload) {
    return "{\"event_id\":\""
        + eventId
        + "\",\"organization_id\":\""
        + TestOrganization.ID
        + "\",\"event_type\":\""
        + eventType
        + "\","
        + field("event_version", eventVersion)
        + field("timestamp", timestamp)
        + field("producer", producer)
        + "\"payload\":"
        + payload
        + "}";
  }

  private static String field(String name, String jsonValue) {
    return jsonValue == null ? "" : "\"" + name + "\":" + jsonValue + ",";
  }

  private String validPayload() {
    return "{\"attempt_id\":\""
        + attemptId
        + "\",\"course_cohort_id\":\""
        + cohortId
        + "\",\"learner_id\":\""
        + learnerId
        + "\",\"challenge_id\":\""
        + challengeId
        + "\",\"transcript\":[{\"role\":\"student\"}]}";
  }
  @Test
  void whenChallengeIdIsAbsentFromPayloadGateIsCalledWithNullAndAttemptIsEvaluatedDirectly() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    // availability returns false by default (Mockito) → evaluate directly
    String payloadWithoutChallengeId =
        "{\"attempt_id\":\""
            + attemptId
            + "\",\"course_cohort_id\":\""
            + cohortId
            + "\",\"learner_id\":\""
            + learnerId
            + "\",\"transcript\":[{\"role\":\"student\"}]}";

    receive(attemptClosed("ATTEMPT_CLOSED", payloadWithoutChallengeId));

    verify(availability).queueWhenUnavailable(eq(attemptId), isNull(), eq(eventId));
    verify(evaluation).evaluate(any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

  @Test
  void theExtendedPayloadAgreedWithTema05IsAcceptedAndEvaluatedLikeTheOldOne() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    String extended =
        "{\"attempt_id\":\""
            + attemptId
            + "\",\"course_cohort_id\":\""
            + cohortId
            + "\",\"learner_id\":\""
            + learnerId
            + "\",\"challenge_id\":\""
            + challengeId
            + "\",\"conversation_id\":null,\"close_reason\":\"SUBMITTED\",\"transcript\":["
            + "{\"interaction_id\":\"c0000000-0000-4000-8000-000000000001\",\"position\":0,"
            + "\"role\":\"student\",\"content\":\"No entiendo mi recursion\","
            + "\"at\":\"2026-10-10T15:01:00Z\",\"outcome\":\"completed\"},"
            + "{\"interaction_id\":\"c0000000-0000-4000-8000-000000000001\",\"position\":1,"
            + "\"role\":\"tutor\",\"content\":\"Que pasa con n?\","
            + "\"at\":\"2026-10-10T15:01:03Z\",\"outcome\":\"completed\"},"
            + "{\"interaction_id\":\"c0000000-0000-4000-8000-000000000002\",\"position\":2,"
            + "\"role\":\"student\",\"content\":\"Y si el caso base falla?\","
            + "\"at\":\"2026-10-10T15:03:00Z\",\"outcome\":\"unavailable\"}]}";

    receive(attemptClosed("ATTEMPT_CLOSED", extended));

    verify(availability).queueWhenUnavailable(eq(attemptId), eq(challengeId), eq(eventId));
    var evaluated = org.mockito.ArgumentCaptor.forClass(ClosedAttempt.class);
    verify(evaluation).evaluate(evaluated.capture());
    assertThat(evaluated.getValue().challengeId()).isEqualTo(challengeId);
    assertThat(evaluated.getValue().transcript()).hasSize(3);
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
    verify(deadLetter, never()).send(anyString(), any(), anyString(), anyString());
  }

  @Test
  void whenTheChallengeHasNoCalibrationTheAttemptIsQueuedAndNotEvaluated() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    when(availability.queueWhenUnavailable(eq(attemptId), eq(challengeId), eq(eventId)))
        .thenReturn(true);

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    verify(evaluation, never()).evaluate(any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

  @Test
  void aChallengeWithoutAssignedCalibrationGoesToDeadLetterAndIsNeverEvaluated() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    when(availability.queueWhenUnavailable(eq(attemptId), eq(challengeId), eq(eventId)))
        .thenThrow(new CalibrationNotAssignedException(challengeId));

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    verify(evaluation, never()).evaluate(any());
    var reason = ArgumentCaptor.forClass(String.class);
    verify(deadLetter)
        .sendRedacted(eq(KafkaTopics.LLM_EVENTS), eq("key"), anyString(), reason.capture());
    assertThat(reason.getValue())
        .contains("sin calibración asignada")
        .contains(challengeId.toString());
  }

  @Test
  void ifTheGateFailsTheErrorPropagatesAndTheAttemptIsNeverEvaluatedWithoutIt() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    when(availability.queueWhenUnavailable(eq(attemptId), eq(challengeId), eq(eventId)))
        .thenThrow(new IllegalStateException("DB error"));

    assertThatThrownBy(() -> receive(attemptClosed("ATTEMPT_CLOSED", validPayload())))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("DB error");

    verify(evaluation, never()).evaluate(any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

  @Test
  void whenTheChallengeHasACalibrationTheAttemptIsEvaluatedDirectly() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    when(availability.queueWhenUnavailable(eq(attemptId), eq(challengeId), eq(eventId)))
        .thenReturn(false);

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    verify(evaluation).evaluate(any());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

  @Test
  void aMessageReceivedTwiceWithTheSameEventIdIsEvaluatedOnlyOnce() {
    when(consumed.wasConsumed(eventId)).thenReturn(false, true);
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString()))
        .thenReturn(true)
        .thenReturn(false);

    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));
    receive(attemptClosed("ATTEMPT_CLOSED", validPayload()));

    verify(evaluation, times(1)).evaluate(any());
  }

  @Test
  void anUnexpectedFailureWithoutADurableOutcomeRequiresRedelivery() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    doThrow(new RuntimeException("DB error")).when(evaluation).evaluate(any());

    assertThatThrownBy(() -> receive(attemptClosed("ATTEMPT_CLOSED", validPayload())))
        .isInstanceOf(RuntimeException.class).hasMessage("DB error");

    verify(evaluation).evaluate(any());
    verify(consumed, never()).tryReserve(any(), anyString(), anyString(), anyString());
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

  @Test
  void ifTheAttemptCannotBeQueuedTheExceptionPropagatesSoTheBusRedelivers() {
    when(consumed.tryReserve(eq(eventId), anyString(), anyString(), anyString())).thenReturn(true);
    doThrow(new IllegalStateException("queue down")).when(evaluation).evaluate(any());

    assertThatThrownBy(() -> receive(attemptClosed("ATTEMPT_CLOSED", validPayload())))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("queue down");
    verify(deadLetter, never()).sendRedacted(anyString(), any(), anyString(), anyString());
  }

}
