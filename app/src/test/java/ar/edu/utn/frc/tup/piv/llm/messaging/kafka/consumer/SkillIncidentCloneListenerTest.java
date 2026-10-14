package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentCloneRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SkillIncidentCloneRepository.CloneLink;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RecipientDirectoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CorrelationFactory;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Kind;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.NotificationRequest.Role;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class SkillIncidentCloneListenerTest {

  private static final String VALID_TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  private final UUID eventId = UUID.randomUUID();
  private final UUID incidentId = UUID.randomUUID();
  private final UUID originId = UUID.randomUUID();
  private final UUID courseId = UUID.randomUUID();
  private final UUID cohortOne = UUID.randomUUID();
  private final UUID cohortTwo = UUID.randomUUID();
  private final UUID cloneOne = UUID.randomUUID();
  private final UUID cloneTwo = UUID.randomUUID();
  private final UUID authorOne = UUID.randomUUID();
  private final UUID authorTwo = UUID.randomUUID();

  private final SkillIncidentCloneRepository clones = mock(SkillIncidentCloneRepository.class);
  private final RecipientDirectoryPort recipients = mock(RecipientDirectoryPort.class);
  private final NotificationPort notifications = mock(NotificationPort.class);
  private final DeadLetterPublisher deadLetter = mock(DeadLetterPublisher.class);
  private final SkillIncidentCloneListener listener =
      new SkillIncidentCloneListener(clones, recipients, notifications, deadLetter,
          new ObjectMapper(), new CorrelationFactory());

  @Test
  void propagatesCrossCohortAndNotifiesEachCloneInItsOwnCohort() {
    when(clones.findDescendants(originId))
        .thenReturn(List.of(new CloneLink(cloneOne, authorOne, cohortOne),
            new CloneLink(cloneTwo, authorTwo, cohortTwo)));
    when(clones.markForReview(eq(incidentId), eq(originId), any(), any(), any())).thenReturn(true);
    when(recipients.resolve(any(), eq(Role.CLONE_AUTHOR), any(), any()))
        .thenAnswer(invocation -> List.of(invocation.getArgument(2, UUID.class)));
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(skillIncident(), courseId.toString(), "req-1", VALID_TRACEPARENT);

    var requests = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(requests.capture(), any());
    assertThat(requests.getAllValues())
        .extracting(NotificationRequest::kind, NotificationRequest::role,
            NotificationRequest::courseCohortId, NotificationRequest::subjectId)
        .containsExactlyInAnyOrder(
            tuple(Kind.SKILL_CLONE_REVIEW_REQUIRED, Role.CLONE_AUTHOR, cohortOne, cloneOne),
            tuple(Kind.SKILL_CLONE_REVIEW_REQUIRED, Role.CLONE_AUTHOR, cohortTwo, cloneTwo));
    verify(clones).markForReview(eq(incidentId), eq(originId), eq(cloneOne), eq(cohortOne), any());
    verify(clones).markForReview(eq(incidentId), eq(originId), eq(cloneTwo), eq(cohortTwo), any());
    verify(recipients).resolve(eq(cohortOne), eq(Role.CLONE_AUTHOR), eq(authorOne), any());
    verify(recipients).resolve(eq(cohortTwo), eq(Role.CLONE_AUTHOR), eq(authorTwo), any());
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), anyString());
  }

  @Test
  void notifiesTheSameAuthorOncePerCloneCohort() {
    UUID sharedAuthor = UUID.randomUUID();
    when(clones.findDescendants(originId))
        .thenReturn(List.of(new CloneLink(cloneOne, sharedAuthor, cohortOne),
            new CloneLink(cloneTwo, sharedAuthor, cohortTwo)));
    when(clones.markForReview(eq(incidentId), eq(originId), any(), any(), any())).thenReturn(true);
    when(recipients.resolve(eq(cohortOne), eq(Role.CLONE_AUTHOR), eq(sharedAuthor), any()))
        .thenReturn(List.of(sharedAuthor));
    when(recipients.resolve(eq(cohortTwo), eq(Role.CLONE_AUTHOR), eq(sharedAuthor), any()))
        .thenReturn(List.of(sharedAuthor));
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(skillIncident(), courseId.toString(), "req-1", VALID_TRACEPARENT);

    var requests = ArgumentCaptor.forClass(NotificationRequest.class);
    verify(notifications, times(2)).request(requests.capture(), any());
    assertThat(requests.getAllValues()).extracting(NotificationRequest::courseCohortId)
        .containsExactlyInAnyOrder(cohortOne, cohortTwo);
    assertThat(requests.getAllValues()).extracting(NotificationRequest::notificationRequestId)
        .doesNotHaveDuplicates();
  }

  @Test
  void aPayloadCohortThatDoesNotMatchTheKafkaKeyIsDeadLettered() {
    UUID otherCourse = UUID.randomUUID();

    listener.onMessage(skillIncident(), otherCourse.toString(), "req-1", VALID_TRACEPARENT);

    verify(clones, never()).findDescendants(any());
    verify(deadLetter).deadLetter(eq(KafkaTopics.EVALUATION_EVENTS), eq(otherCourse.toString()),
        eq(SkillIncidentCloneListener.COHORT_KEY_MISMATCH), eq(skillIncident()));
  }

  @Test
  void aNonUuidKafkaKeyIsIgnoredAndTheEventStillPropagates() {
    when(clones.findDescendants(originId))
        .thenReturn(List.of(new CloneLink(cloneOne, authorOne, cohortOne)));
    when(clones.markForReview(eq(incidentId), eq(originId), eq(cloneOne), eq(cohortOne), any()))
        .thenReturn(true);
    when(recipients.resolve(eq(cohortOne), eq(Role.CLONE_AUTHOR), eq(authorOne), any()))
        .thenReturn(List.of(authorOne));
    when(notifications.request(any(), any())).thenReturn(true);

    listener.onMessage(skillIncident(), "key-no-uuid", "req-1", VALID_TRACEPARENT);

    verify(clones).findDescendants(originId);
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), anyString());
  }

  @Test
  void replayingTheSameIncidentRetriesNotificationThroughIdempotentOutbox() {
    when(clones.findDescendants(originId))
        .thenReturn(List.of(new CloneLink(cloneOne, authorOne, cohortOne)));
    when(clones.markForReview(eq(incidentId), eq(originId), eq(cloneOne), eq(cohortOne), any()))
        .thenReturn(false);
    when(recipients.resolve(eq(cohortOne), eq(Role.CLONE_AUTHOR), eq(authorOne), any()))
        .thenReturn(List.of(authorOne));
    when(notifications.request(any(), any())).thenReturn(false);

    listener.onMessage(skillIncident(), "key", "req-1", VALID_TRACEPARENT);

    verify(notifications).request(any(NotificationRequest.class), any());
  }

  @Test
  void otherEventTypesOnTheSameTopicAreIgnored() {
    listener.onMessage(
        "{\"event_id\":\"" + eventId + "\",\"event_type\":\"SCORE_CALCULATED\",\"payload\":{}}", "key",
        "req-1", VALID_TRACEPARENT);

    verify(clones, never()).findDescendants(any());
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), anyString());
  }

  @Test
  void anIncidentWithoutScopeOrLineageGoesToDeadLetterWithRawBody() {
    String raw =
        "{\"event_id\":\"" + eventId + "\",\"event_type\":\"SKILL_INCIDENT_OPENED\","
            + "\"payload\":{\"incident_id\":\"" + incidentId + "\"}}";
    listener.onMessage(raw, "key", "req-1", VALID_TRACEPARENT);

    verify(clones, never()).findDescendants(any());
    verify(deadLetter).deadLetter(eq(KafkaTopics.EVALUATION_EVENTS), eq("key"),
        eq(SkillIncidentCloneListener.PAYLOAD_INVALID), eq(raw));
  }

  @Test
  void malformedJsonGoesToDeadLetterBeforeReadingAnyBody() {
    String raw = "no es json {";
    listener.onMessage(raw, "key", "req-1", VALID_TRACEPARENT);

    verify(deadLetter).deadLetter(eq(KafkaTopics.EVALUATION_EVENTS), eq("key"),
        eq(SkillIncidentCloneListener.JSON_INVALID), eq(raw));
  }

  @Test
  void anEnvelopeWithoutEventIdGoesToDeadLetter() {
    String raw = "{\"event_type\":\"SKILL_INCIDENT_OPENED\",\"payload\":{}}";
    listener.onMessage(raw, "key", "req-1", VALID_TRACEPARENT);

    verify(deadLetter).deadLetter(eq(KafkaTopics.EVALUATION_EVENTS), eq("key"),
        eq(SkillIncidentCloneListener.EVENT_ID_INVALID), eq(raw));
  }

  @Test
  void aRepositoryFailurePropagatesSoKafkaRetriesThePartition() {
    when(clones.findDescendants(originId))
        .thenThrow(new DataAccessResourceFailureException("db caida"));

    assertThatThrownBy(
        () -> listener.onMessage(skillIncident(), "key", "req-1",
            VALID_TRACEPARENT))
        .isInstanceOf(DataAccessResourceFailureException.class);
    verify(deadLetter, never()).deadLetter(anyString(), any(), any(), anyString());
  }

  @Test
  void aDirectoryFailurePropagatesSoKafkaRetriesThePartition() {
    when(clones.findDescendants(originId))
        .thenReturn(List.of(new CloneLink(cloneOne, authorOne, cohortOne)));
    when(clones.markForReview(eq(incidentId), eq(originId), eq(cloneOne), eq(cohortOne), any()))
        .thenReturn(true);
    when(recipients.resolve(eq(cohortOne), eq(Role.CLONE_AUTHOR), any(), any()))
        .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "directorio caido"));

    assertThatThrownBy(
        () -> listener.onMessage(skillIncident(), "key", "req-1",
            VALID_TRACEPARENT))
        .isInstanceOf(ResponseStatusException.class);
  }

  @Test
  void aCloneWithoutAuthorIsMarkedButNotNotified() {
    when(clones.findDescendants(originId))
        .thenReturn(List.of(new CloneLink(cloneOne, null, cohortOne)));
    when(clones.markForReview(eq(incidentId), eq(originId), eq(cloneOne), eq(cohortOne), any()))
        .thenReturn(true);

    listener.onMessage(skillIncident(), "key", "req-1",
        VALID_TRACEPARENT);

    verify(recipients, never()).resolve(any(), any(), any(), any());
    verify(notifications, never()).request(any(), any());
  }

  @Test
  void correlationFallsBackToAValidTraceparentWhenTheHeaderIsNotW3c() {
    CorrelationFactory.Correlation correlation =
        new CorrelationFactory().resolve("req-1", "traza-no-w3c", eventId);

    assertThat(correlation.requestId()).isEqualTo("req-1");
    assertThat(correlation.traceparent())
        .matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");
  }

  @Test
  void correlationDerivesTheRequestIdFromTheEventWhenMissing() {
    CorrelationFactory.Correlation correlation =
        new CorrelationFactory().resolve(" ", VALID_TRACEPARENT, eventId);

    assertThat(correlation.requestId()).isEqualTo(eventId.toString());
    assertThat(correlation.traceparent()).isEqualTo(VALID_TRACEPARENT);
  }

  private String skillIncident() {
    return "{\"event_id\":\"" + eventId + "\",\"event_type\":\"SKILL_INCIDENT_OPENED\","
        + "\"payload\":{\"incident_id\":\"" + incidentId + "\",\"origin_skill_version_id\":\""
        + originId + "\",\"course_cohort_id\":\"" + courseId + "\"}}";
  }
}
