package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IncidentAffectedCoursesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class IncidentNotificationListenerTest {

  private static final String REQUEST_ID = "req-1";
  private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  private final UUID eventId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID incidentId = UUID.randomUUID();
  private final UUID adminId = UUID.randomUUID();
  private final UUID teacherId = UUID.randomUUID();

  private final RecipientDirectoryPort recipients = mock(RecipientDirectoryPort.class);
  private final IncidentAffectedCoursesPort affectedCourses = mock(IncidentAffectedCoursesPort.class);
  private final NotificationPort notifications = mock(NotificationPort.class);
  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final IncidentNotificationListener listener =
      new IncidentNotificationListener(
          recipients, affectedCourses, notifications, deadLetter, new ObjectMapper(),
          new CorrelationFactory());

  @BeforeEach
  void affectedCohortExistsForIncident() {
    when(affectedCourses.findAffectedCourses(incidentId)).thenReturn(List.of(cohortId));
  }

  @Test
  void anUnavailableEventNotifiesAdminsAndTeachersOfTheCohort() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any()))
        .thenReturn(List.of(teacherId));
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(unavailable(incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT);

    var request = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(request.capture(), any());
    assertThat(request.getAllValues()).extracting(NotificationRequest::recipientId)
        .containsExactlyInAnyOrder(adminId, teacherId);
    assertThat(request.getAllValues()).allSatisfy(stored -> {
      assertThat(stored.kind()).isEqualTo(Kind.EVALUATOR_UNAVAILABLE);
      assertThat(stored.courseCohortId()).isEqualTo(cohortId);
      assertThat(stored.sourceEventId()).isEqualTo(incidentId);
      assertThat(stored.subjectId()).isEqualTo(incidentId);
    });
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), anyString());
  }

  @Test
  void aDuplicatedEventKeepsTheSameIdempotencyKeyAndDoesNotDependOnConsumedEvents() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(unavailable(incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT);
    listener.onMessage(unavailable(incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT);

    var request = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(request.capture(), any());
    assertThat(request.getAllValues().get(0).notificationRequestId())
        .isEqualTo(request.getAllValues().get(1).notificationRequestId());
  }

  @Test
  void replayingTheIncidentWithAnotherEventIdKeepsTheSameNotificationIdentity() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(true);

    UUID replayedEventId = UUID.randomUUID();
    listener.onMessage(unavailable(incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT);
    listener.onMessage(
        unavailable(replayedEventId, incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT);

    var request = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(request.capture(), any());
    assertThat(request.getAllValues())
        .allSatisfy(stored -> assertThat(stored.sourceEventId()).isEqualTo(incidentId));
    assertThat(request.getAllValues().get(0).notificationRequestId())
        .isEqualTo(request.getAllValues().get(1).notificationRequestId());
  }

  @Test
  void theTraceHeadersArePropagatedToTheDurableRequest() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(unavailable(incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT);

    var correlation = ArgumentCaptor.forClass(NotificationPort.Correlation.class);
    verify(notifications).request(any(), correlation.capture());
    assertThat(correlation.getValue().requestId()).isEqualTo(REQUEST_ID);
    assertThat(correlation.getValue().traceparent()).isEqualTo(TRACEPARENT);
  }

  @Test
  void aRecoveredEventWithoutCourseInThePayloadFallsBackToTheMessageKey() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(recovered(incidentId), cohortId.toString(), REQUEST_ID, TRACEPARENT);

    var request = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications).request(request.capture(), any());
    assertThat(request.getValue().kind()).isEqualTo(Kind.EVALUATOR_RECOVERED);
  }

  @Test
  void recoveryNotifiesEveryCohortRetainedForTheIncident() {
    UUID firstCohort = UUID.randomUUID();
    when(affectedCourses.findAffectedCourses(incidentId))
        .thenReturn(List.of(firstCohort, cohortId));
    when(recipients.resolve(eq(firstCohort), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(firstCohort), eq(Role.TEACHER), isNull(), any()))
        .thenReturn(List.of());
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any()))
        .thenReturn(List.of());

    listener.onMessage(recovered(incidentId), cohortId.toString(), REQUEST_ID, TRACEPARENT);

    var request = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(request.capture(), any());
    assertThat(request.getAllValues()).extracting(NotificationRequest::courseCohortId)
        .containsExactlyInAnyOrder(firstCohort, cohortId);
    assertThat(request.getAllValues()).allSatisfy(stored ->
        assertThat(stored.kind()).isEqualTo(Kind.EVALUATOR_RECOVERED));
  }

  @Test
  void aForeignCohortInTheEventCannotReceiveAnIncidentNotification() {
    UUID foreignCohort = UUID.randomUUID();

    listener.onMessage(unavailable(incidentId, foreignCohort),
        foreignCohort.toString(), REQUEST_ID, TRACEPARENT);

    verify(deadLetter).deadLetter(eq(KafkaTopics.EVALUATION_EVENTS),
        eq(foreignCohort.toString()),
        eq(IncidentNotificationListener.INCIDENT_PAYLOAD_INVALID),
        anyString());
    verifyNoInteractions(recipients, notifications);
  }

  @Test
  void malformedJsonGoesToDeadLetterWithTheRawContentAndWithoutNotifying() {
    String rawValue = "no es json {";
    listener.onMessage(rawValue, "key", REQUEST_ID, TRACEPARENT);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(IncidentNotificationListener.EVENT_JSON_INVALID),
            eq(rawValue));
    verify(notifications, never()).request(any(), any());
  }

  @Test
  void anEnvelopeWithoutEventIdGoesToDeadLetter() {
    String rawValue = "{\"event_type\":\"EVALUATOR_UNAVAILABLE\",\"payload\":{}}";
    listener.onMessage(rawValue, "key", null, null);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(IncidentNotificationListener.EVENT_ID_INVALID),
            eq(rawValue));
  }

  @Test
  void anUnavailableEventWithoutIncidentGoesToDeadLetter() {
    String rawValue = unavailable(null, cohortId);
    listener.onMessage(rawValue, "key", REQUEST_ID, TRACEPARENT);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(IncidentNotificationListener.INCIDENT_PAYLOAD_INVALID),
            eq(rawValue));
    verify(notifications, never()).request(any(), any());
  }

  @Test
  void anotherEventTypeOnTheSameTopicIsIgnored() {
    listener.onMessage(
        "{\"event_id\":\"" + eventId + "\",\"event_type\":\"SCORE_DEFERRED\",\"payload\":{}}",
        "key",
        REQUEST_ID,
        TRACEPARENT);

    verifyNoInteractions(recipients);
    verify(notifications, never()).request(any(), any());
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), anyString());
  }

  @Test
  void aTransientDirectoryFailurePropagatesSoKafkaRetries() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenThrow(new IllegalStateException("503"));

    assertThatThrownBy(
            () -> listener.onMessage(unavailable(incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT))
        .isInstanceOf(IllegalStateException.class);
    verify(notifications, never()).request(any(), any());
  }

  @Test
  void anIncidentWithoutRetainedCohortsGoesToDeadLetter() {
    when(affectedCourses.findAffectedCourses(incidentId)).thenReturn(List.of());

    String rawValue = unavailable(incidentId, cohortId);
    listener.onMessage(rawValue, "key", REQUEST_ID, TRACEPARENT);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(IncidentNotificationListener.INCIDENT_PAYLOAD_INVALID),
            eq(rawValue));
    verifyNoInteractions(recipients, notifications);
  }

  @Test
  void theRealConsumedPayloadIsPersistedInTheDeadLetterInsteadOfNull() {
    String rawValue = "{\"event_type\":\"EVALUATOR_UNAVAILABLE\",\"payload\":{}}";

    listener.onMessage(rawValue, "key", REQUEST_ID, TRACEPARENT);

    var capturedRaw = ArgumentCaptor.forClass(String.class);
    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(IncidentNotificationListener.EVENT_ID_INVALID),
            capturedRaw.capture());
    assertThat(capturedRaw.getValue()).isEqualTo(rawValue);
  }

  @Test
  void aNullDirectoryResultIsTreatedAsNoRecipients() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any())).thenReturn(null);
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(null);

    listener.onMessage(unavailable(incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT);

    verify(notifications, never()).request(any(), any());
  }

  @Test
  void anAlreadyPersistedRequestIsDeduplicatedSilently() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(false);

    listener.onMessage(unavailable(incidentId, cohortId), "key", REQUEST_ID, TRACEPARENT);

    verify(notifications).request(any(), any());
  }

  @Test
  void missingOrInvalidHeadersYieldAValidGeneratedCorrelation() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(unavailable(incidentId, cohortId), "key", null, null);
    listener.onMessage(unavailable(incidentId, cohortId), "key", "    ", "invalid");
    listener.onMessage(unavailable(incidentId, cohortId), "key", "x".repeat(129), null);

    var correlation = ArgumentCaptor.forClass(NotificationPort.Correlation.class);
    verify(notifications, times(3)).request(any(), correlation.capture());
    assertThat(correlation.getAllValues()).allSatisfy(value -> {
      assertThat(value.requestId()).isNotBlank();
      assertThat(value.traceparent()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
    });
  }

  private String unavailable(UUID incident, UUID cohort) {
    return unavailable(eventId, incident, cohort);
  }

  private String unavailable(UUID envelopeEventId, UUID incident, UUID cohort) {
    return "{\"event_id\":\""
        + envelopeEventId
        + "\",\"event_type\":\"EVALUATOR_UNAVAILABLE\",\"producer\":\"llm-service\",\"payload\":{"
        + "\"incident_id\":"
        + json(incident)
        + ",\"reason_code\":\"MODEL_UNAVAILABLE\",\"course_cohort_id\":"
        + json(cohort)
        + ",\"affectedAttemptCount\":1}}";
  }

  private String recovered(UUID incident) {
    return "{\"event_id\":\""
        + eventId
        + "\",\"event_type\":\"EVALUATOR_RECOVERED\",\"producer\":\"llm-service\",\"payload\":{"
        + "\"incident_id\":"
        + json(incident)
        + "}}";
  }

  private static String json(UUID value) {
    return value == null ? "null" : "\"" + value + "\"";
  }
}
