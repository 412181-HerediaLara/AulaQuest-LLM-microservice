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

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationScopePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.PermanentNotificationException;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RetryExhaustedNotificationListenerTest {

  private static final String REQUEST_ID = "req-2";
  private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  private final UUID eventId = UUID.randomUUID();
  private final UUID cohortId = UUID.randomUUID();
  private final UUID attemptId = UUID.randomUUID();
  private final UUID learnerId = UUID.randomUUID();
  private final UUID adminId = UUID.randomUUID();
  private final UUID teacherId = UUID.randomUUID();

  private final RecipientDirectoryPort recipients = mock(RecipientDirectoryPort.class);
  private final DeferredEvaluationScopePort evaluationScope = mock(DeferredEvaluationScopePort.class);
  private final NotificationPort notifications = mock(NotificationPort.class);
  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final RetryExhaustedNotificationListener listener =
      new RetryExhaustedNotificationListener(
          recipients, evaluationScope, notifications, deadLetter, new ObjectMapper(),
          new CorrelationFactory());

  @BeforeEach
  void attemptBelongsToTheCohort() {
    when(evaluationScope.findCourseCohortId(attemptId)).thenReturn(Optional.of(cohortId));
  }

  @Test
  void aRetryExhaustedEventNotifiesAdminsAndTeachersOfTheCohort() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any()))
        .thenReturn(List.of(teacherId));
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(exhausted(), "key", REQUEST_ID, TRACEPARENT);

    var request = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(request.capture(), any());
    assertThat(request.getAllValues()).extracting(NotificationRequest::recipientId)
        .containsExactlyInAnyOrder(adminId, teacherId);
    assertThat(request.getAllValues()).allSatisfy(stored -> {
      assertThat(stored.kind()).isEqualTo(Kind.SCORE_DEFERRED_RETRY_EXHAUSTED);
      assertThat(stored.subjectId()).isEqualTo(attemptId);
      assertThat(stored.courseCohortId()).isEqualTo(cohortId);
    });
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), any());
  }

  @Test
  void aDuplicatedEventKeepsTheSameIdempotencyKey() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(exhausted(), "key", REQUEST_ID, TRACEPARENT);
    listener.onMessage(exhausted(), "key", REQUEST_ID, TRACEPARENT);

    var request = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(request.capture(), any());
    assertThat(request.getAllValues().get(0).notificationRequestId())
        .isEqualTo(request.getAllValues().get(1).notificationRequestId());
  }

  @Test
  void aForeignCohortCannotReceiveTheRetryExhaustedAlert() {
    UUID foreignCohort = UUID.randomUUID();
    String forged = exhausted().replace(cohortId.toString(), foreignCohort.toString());

    listener.onMessage(forged, foreignCohort.toString(), REQUEST_ID, TRACEPARENT);

    verify(deadLetter).deadLetter(eq(KafkaTopics.EVALUATION_EVENTS),
        eq(foreignCohort.toString()),
        eq(RetryExhaustedNotificationListener.RETRY_EXHAUSTED_PAYLOAD_INVALID),
        eq(forged));
    verifyNoInteractions(recipients, notifications);
  }

  @Test
  void anUnknownAttemptIsRetryableInsteadOfImmediatelyDeadLettered() {
    when(evaluationScope.findCourseCohortId(attemptId)).thenReturn(Optional.empty());

    assertThatThrownBy(
            () -> listener.onMessage(exhausted(), cohortId.toString(), REQUEST_ID, TRACEPARENT))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(RetryExhaustedNotificationListener.RETRY_EXHAUSTED_SCOPE_NOT_VISIBLE);
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), any());
    verifyNoInteractions(recipients, notifications);
  }

  @Test
  void aPermanentDirectoryFailureGoesToDeadLetterWithoutRetrying() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenThrow(new PermanentNotificationException("RECIPIENT_DIRECTORY_FORBIDDEN"));

    listener.onMessage(exhausted(), "key", REQUEST_ID, TRACEPARENT);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq("RECIPIENT_DIRECTORY_FORBIDDEN"),
            eq(exhausted()));
    verify(notifications, never()).request(any(), any());
  }

  @Test
  void aNullRecipientGoesToDeadLetterWithoutRetrying() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(Arrays.asList(adminId, null));
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(exhausted(), "key", REQUEST_ID, TRACEPARENT);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(NotificationRequest.RECIPIENT_INVALID),
            eq(exhausted()));
  }

  @Test
  void aMalformedJsonGoesToDeadLetterWithItsRawContent() {
    listener.onMessage("{ roto", "key", REQUEST_ID, TRACEPARENT);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(RetryExhaustedNotificationListener.EVENT_JSON_INVALID),
            eq("{ roto"));
    verify(notifications, never()).request(any(), any());
  }

  @Test
  void anEnvelopeWithoutEventIdGoesToDeadLetter() {
    String raw =
        "{\"event_type\":\"SCORE_DEFERRED_RETRY_EXHAUSTED\",\"payload\":{}}";
    listener.onMessage(raw, "key", null, null);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(RetryExhaustedNotificationListener.EVENT_ID_INVALID),
            eq(raw));
  }

  @Test
  void anExhaustedEventWithoutAttemptOrCourseGoesToDeadLetter() {
    String raw =
        "{\"event_id\":\""
            + eventId
            + "\",\"event_type\":\"SCORE_DEFERRED_RETRY_EXHAUSTED\",\"payload\":"
            + "{\"attempt_id\":null,\"course_cohort_id\":null}}";
    listener.onMessage(raw, "key", REQUEST_ID, TRACEPARENT);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq("key"),
            eq(RetryExhaustedNotificationListener.RETRY_EXHAUSTED_PAYLOAD_INVALID),
            eq(raw));
    verify(notifications, never()).request(any(), any());
  }

  @Test
  void aDeadLetteredEventPersistsItsRealRawValueInsteadOfNull() {
    UUID foreignCohort = UUID.randomUUID();
    String raw = exhausted().replace(cohortId.toString(), foreignCohort.toString());

    listener.onMessage(raw, foreignCohort.toString(), REQUEST_ID, TRACEPARENT);

    var publisher = ArgumentCaptor.forClass(String.class);
    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq(foreignCohort.toString()),
            eq(RetryExhaustedNotificationListener.RETRY_EXHAUSTED_PAYLOAD_INVALID),
            publisher.capture());
    assertThat(publisher.getValue()).isNotNull().isEqualTo(raw);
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
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), any());
  }

  @Test
  void aTransientDirectoryFailurePropagatesSoKafkaRetries() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenThrow(new IllegalStateException("503"));

    assertThatThrownBy(() -> listener.onMessage(exhausted(), "key", REQUEST_ID, TRACEPARENT))
        .isInstanceOf(IllegalStateException.class);
    verify(notifications, never()).request(any(), any());
  }

  @Test
  void aNullDirectoryResultIsTreatedAsNoRecipients() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any())).thenReturn(null);
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(null);

    listener.onMessage(exhausted(), "key", REQUEST_ID, TRACEPARENT);

    verify(notifications, never()).request(any(), any());
  }

  @Test
  void anAlreadyPersistedRequestIsDeduplicatedSilently() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(false);

    listener.onMessage(exhausted(), "key", REQUEST_ID, TRACEPARENT);

    verify(notifications).request(any(), any());
  }

  @Test
  void aForeignMessageKeyCannotScopeTheAttempt() {
    String withoutDeclaredCourse =
        "{\"event_id\":\""
            + eventId
            + "\",\"event_type\":\"SCORE_DEFERRED_RETRY_EXHAUSTED\",\"payload\":{"
            + "\"attempt_id\":\""
            + attemptId
            + "\",\"course_cohort_id\":null}}";
    UUID foreignCohort = UUID.randomUUID();

    listener.onMessage(withoutDeclaredCourse, foreignCohort.toString(), REQUEST_ID, TRACEPARENT);

    verify(deadLetter)
        .deadLetter(
            eq(KafkaTopics.EVALUATION_EVENTS),
            eq(foreignCohort.toString()),
            eq(RetryExhaustedNotificationListener.RETRY_EXHAUSTED_PAYLOAD_INVALID),
            eq(withoutDeclaredCourse));
    verifyNoInteractions(recipients, notifications);
  }

  @Test
  void missingOrInvalidHeadersYieldAValidGeneratedCorrelation() {
    when(recipients.resolve(eq(cohortId), eq(Role.ADMIN), isNull(), any()))
        .thenReturn(List.of(adminId));
    when(recipients.resolve(eq(cohortId), eq(Role.TEACHER), isNull(), any())).thenReturn(List.of());
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(exhausted(), "key", null, null);
    listener.onMessage(exhausted(), "key", "   ", "invalid");
    listener.onMessage(exhausted(), "key", "y".repeat(129), null);

    var correlation = ArgumentCaptor.forClass(NotificationPort.Correlation.class);
    verify(notifications, times(3)).request(any(), correlation.capture());
    assertThat(correlation.getAllValues()).allSatisfy(value -> {
      assertThat(value.requestId()).isNotBlank();
      assertThat(value.traceparent()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
    });
  }

  private String exhausted() {
    return "{\"event_id\":\""
        + eventId
        + "\",\"event_type\":\"SCORE_DEFERRED_RETRY_EXHAUSTED\",\"producer\":\"llm-service\","
        + "\"payload\":{\"attempt_id\":\""
        + attemptId
        + "\",\"course_cohort_id\":\""
        + cohortId
        + "\",\"learner_id\":\""
        + learnerId
        + "\",\"attempt_count\":5}}";
  }
}
