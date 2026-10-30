package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;

/** Los cuatro casos en que el evaluador manda un aviso a dead-letter: en ninguno queda texto del
 * alumno, ni en lo que se guarda ni en el log (US #4993, tarea #5007). */
class AttemptClosedDeadLetterRedactionTest {
  private static final String SECRET = "ana.perez@alumno.edu.ar no entiende su recursión";
  private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  private final UUID eventId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID challengeId = UUID.randomUUID();
  private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
  private final KafkaConsumedEventsRepository consumed = mock(KafkaConsumedEventsRepository.class);
  private final AttemptEvaluationService evaluation = mock(AttemptEvaluationService.class);
  private final EvaluationAvailabilityService availability = mock(EvaluationAvailabilityService.class);
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);
  private final PracticeAttemptClosedListener listener =
      new PracticeAttemptClosedListener(
          new InboundEventGate(consumed, ownership, new OrganizationScopeContext("on")),
          new AttemptClosedRejectionNotifier(
              new DeadLetterPublisher(jdbc),
              mock(KafkaEventProducer.class),
              mock(CourseOrganizationRegistry.class),
              new OrganizationScopeContext("on")),
          evaluation,
          availability,
          new ObjectMapper(),
          new AttemptEvaluationGuard(), transactionManager());
  private final List<ListAppender<ILoggingEvent>> appenders = new ArrayList<>();

  private static org.springframework.transaction.PlatformTransactionManager transactionManager() {
    var manager = mock(org.springframework.transaction.PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
    return manager;
  }

  @BeforeEach
  void captureTheLogs() {
    for (Class<?> type : List.of(DeadLetterPublisher.class, PracticeAttemptClosedListener.class)) {
      var appender = new ListAppender<ILoggingEvent>();
      appender.start();
      ((Logger) LoggerFactory.getLogger(type)).addAppender(appender);
      appenders.add(appender);
    }
    when(consumed.tryReserve(any(), anyString(), anyString(), anyString())).thenReturn(true);
    when(ownership.claim(any(), any())).thenReturn(TestOrganization.ID);
  }

  @AfterEach
  void releaseTheLogs() {
    ((Logger) LoggerFactory.getLogger(DeadLetterPublisher.class)).detachAppender(appenders.get(0));
    ((Logger) LoggerFactory.getLogger(PracticeAttemptClosedListener.class))
        .detachAppender(appenders.get(1));
  }

  private String payload(String attempt) {
    return "{\"attempt_id\":\"" + attempt + "\",\"course_cohort_id\":\"" + cohortId + "\","
        + "\"learner_id\":\"" + UUID.randomUUID() + "\",\"challenge_id\":\"" + challengeId + "\","
        + "\"transcript\":[{\"role\":\"student\",\"content\":\"" + SECRET + "\"}]}";
  }

  private String envelope(String eventIdText, String payload) {
    return "{\"event_id\":\"" + eventIdText + "\",\"event_type\":\"ATTEMPT_CLOSED\",\"event_version\":1,"
        + "\"timestamp\":\"2026-09-20T15:00:00Z\",\"producer\":\"tema-05-practice-service\","
        + "\"payload\":" + payload + "}";
  }

  private void receive(String rawValue) {
    listener.onMessage(
        rawValue, attemptId.toString(), Map.of("traceparent", TRACEPARENT, "X-Request-Id", "req-1"));
  }

  /** Lo que se insertó en dead-letter: tópico, clave, metadatos y motivo, en ese orden. */
  private Object[] stored() {
    var sql = ArgumentCaptor.forClass(String.class);
    var args = ArgumentCaptor.forClass(Object[].class);
    verify(jdbc).update(sql.capture(), args.capture());
    assertThat(sql.getValue()).contains("event_dead_letter").contains("payload").doesNotContain("raw_value");
    return args.getValue();
  }

  private void assertNothingOfTheLearnerIsKeptOrLogged(Object[] stored, String expectedReason) {
    assertThat(stored).hasSize(4);
    assertThat(stored[3]).isEqualTo(expectedReason);
    for (Object value : stored) {
      assertThat(String.valueOf(value)).doesNotContain("ana.perez", "recursión");
    }
    assertThat(appenders)
        .flatExtracting(appender -> appender.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .isNotEmpty()
        .allSatisfy(message -> assertThat(message).doesNotContain("ana.perez", "recursión"));
  }

  @Test
  void aMalformedEventIsStoredWithAFixedReasonThatQuotesNothing() {
    receive("{\"transcript\": " + SECRET);

    Object[] stored = stored();

    assertNothingOfTheLearnerIsKeptOrLogged(stored, "JSON malformado");
    assertThat(String.valueOf(stored[2])).contains("size_bytes", "sha256").doesNotContain("attempt_id");
  }

  @Test
  void anEventRejectedByTheContractKeepsItsIdentifiersOnly() {
    receive(envelope("no-es-uuid", payload(attemptId.toString())));

    Object[] stored = stored();

    assertNothingOfTheLearnerIsKeptOrLogged(stored, "event_id no es un UUID válido");
    assertThat(String.valueOf(stored[2])).contains(attemptId.toString(), cohortId.toString());
  }

  @Test
  void everyRejectionIsLoggedWithTheRequestIdOfTheEvent() {
    receive("{\"transcript\": " + SECRET);
    receive(envelope("no-es-uuid", payload(attemptId.toString())));
    receive(envelope(eventId.toString(), payload("no-es-uuid")));

    assertThat(appenders.get(0).list)
        .hasSize(3)
        .allSatisfy(
            event ->
                assertThat(event.getMDCPropertyMap())
                    .containsEntry("requestId", "req-1")
                    .containsEntry("traceparent", TRACEPARENT));
    assertThat(MDC.get("requestId")).isNull();
    assertThat(MDC.get("traceparent")).isNull();
  }

  @Test
  void aMalformedCorrelationHeaderNeverReachesTheLog() {
    listener.onMessage(
        envelope(eventId.toString(), payload(attemptId.toString())),
        attemptId.toString(),
        Map.of("traceparent", SECRET, "X-Request-Id", " "));

    assertThat(appenders.get(0).list)
        .singleElement()
        .satisfies(event -> assertThat(event.getMDCPropertyMap()).isEmpty());
  }

  @ParameterizedTest
  @ValueSource(strings = {"req\n1", "req\r1", "req\t1", "req\u00001", "req\u00851",
      "req\u20281", "req\u20291"})
  void controlsInRequestIdAreRejectedWithoutLoggingTheirContents(String requestId) {
    listener.onMessage(
        envelope(eventId.toString(), payload(attemptId.toString())),
        attemptId.toString(),
        Map.of("traceparent", TRACEPARENT, "X-Request-Id", requestId));

    Object[] stored = stored();
    assertThat(String.valueOf(stored[3])).contains("header X-Request-Id", "caracteres de control");
    assertThat(appenders.get(0).list).singleElement().satisfies(event -> {
      assertThat(event.getMDCPropertyMap()).doesNotContainKey("requestId")
          .containsEntry("traceparent", TRACEPARENT);
      assertThat(event.getFormattedMessage()).doesNotContain(requestId);
    });
    assertThat(MDC.get("requestId")).isNull();
    assertThat(MDC.get("traceparent")).isNull();
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {SECRET, "", "1-1-1-1-1", "550e8400e29b41d4a716446655440000"})
  void aMalformedKafkaKeyIsNotKeptInTheRedactedDeadLetter(String key) {
    listener.onMessage("{\"transcript\": " + SECRET, key,
        Map.of("traceparent", TRACEPARENT, "X-Request-Id", "req-1"));

    Object[] stored = stored();
    assertThat(stored[1]).isNull();
    assertNothingOfTheLearnerIsKeptOrLogged(stored, "JSON malformado");
  }

  @Test
  void aValidKafkaKeyIsPreservedForDiagnosis() {
    receive("{\"transcript\": " + SECRET);

    assertThat(stored()[1]).isEqualTo(attemptId.toString());
  }

  @Test
  void anEventWithoutValidAttemptDataKeepsWhatIsWellFormed() {
    receive(envelope(eventId.toString(), payload("no-es-uuid")));

    Object[] stored = stored();

    assertNothingOfTheLearnerIsKeptOrLogged(
        stored, "ATTEMPT_CLOSED sin attempt_id, course_cohort_id, learner_id o transcript válidos");
    assertThat(String.valueOf(stored[2]))
        .contains(eventId.toString(), cohortId.toString())
        .doesNotContain("no-es-uuid");
  }

  @Test
  void aChallengeWithoutCalibrationKeepsTheAttemptAndTheCourse() {
    when(availability.queueWhenUnavailable(eq(attemptId), eq(challengeId), eq(eventId)))
        .thenThrow(new CalibrationNotAssignedException(challengeId));

    receive(envelope(eventId.toString(), payload(attemptId.toString())));

    Object[] stored = stored();
    assertNothingOfTheLearnerIsKeptOrLogged(stored, "Desafío sin calibración asignada: " + challengeId);
    assertThat(String.valueOf(stored[2])).contains(attemptId.toString(), cohortId.toString());
  }
}
