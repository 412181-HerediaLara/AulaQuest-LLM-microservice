package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseProfessorMembershipListenerTest {
  private final PersonalKeyMembershipPort activations = mock(PersonalKeyMembershipPort.class);
  private final EventCourseOwnership ownership = mock(EventCourseOwnership.class);
  private final DeadLetterPublisher dead = mock(DeadLetterPublisher.class);
  private final CourseProfessorMembershipListener listener = new CourseProfessorMembershipListener(
      activations, ownership, new OrganizationScopeContext(), dead, new ObjectMapper());
  private final UUID course = UUID.randomUUID();
  private final UUID professor = UUID.randomUUID();
  private final UUID organization = UUID.randomUUID();
  private final Map<String, Object> headers = Map.of(
      IdentityHeaders.TRACEPARENT, "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01",
      IdentityHeaders.REQUEST_ID, "req-1");

  private String event(String type, String payload) {
    return "{\"event_id\":\"" + UUID.randomUUID() + "\",\"event_type\":\"" + type + "\","
        + "\"event_version\":1,\"timestamp\":\"2026-10-31T12:00:00Z\","
        + "\"producer\":\"tema-02-courses-service\",\"organization_id\":\"" + organization
        + "\",\"payload\":" + payload + "}";
  }

  private String assigned(String role) {
    return event("PROFESSOR_ASSIGNED", "{\"course_cohort_id\":\"" + course + "\",\"professor_id\":\"" + professor
        + "\",\"role\":\"" + role + "\"}");
  }

  @Test
  void unassignedDeactivatesTheProfessorsActivationsUnderTheCourseOrganization() {
    when(ownership.claim(any(), eq(course))).thenReturn(organization);
    List<Optional<UUID>> bound = new ArrayList<>();
    when(activations.deactivateByMembership(professor, course, "PROFESSOR_UNASSIGNED")).thenAnswer(call -> {
      bound.add(OrganizationScopeContext.current());
      return 2;
    });

    listener.onMessage(event("PROFESSOR_UNASSIGNED", "{\"course_cohort_id\":\"" + course + "\",\"professor_id\":\""
        + professor + "\"}"), "key", headers);

    verify(activations).deactivateByMembership(professor, course, "PROFESSOR_UNASSIGNED");
    assertThat(bound).containsExactly(Optional.of(organization));
    assertThat(OrganizationScopeContext.current()).as("el scope se suelta").isEmpty();
    verifyNoInteractions(dead);
  }

  @Test
  void assignedAsReadOnlyDeactivatesAndAsWriterDoesNot() {
    when(ownership.claim(any(), eq(course))).thenReturn(organization);

    listener.onMessage(assigned("PROFESSOR_READ_ONLY"), "key", headers);
    verify(activations).deactivateByMembership(professor, course, "PROFESSOR_READ_ONLY");

    listener.onMessage(assigned("PROFESSOR"), "key", headers);
    listener.onMessage(assigned("GESTOR"), "key", headers);
    verify(activations, org.mockito.Mockito.times(1)).deactivateByMembership(any(), any(), any());
    verifyNoInteractions(dead);
  }

  @Test
  void theSameEventTwiceAsksTwiceAndTheRepositoryRecordsOnlyTheFirst() {
    when(ownership.claim(any(), eq(course))).thenReturn(organization);
    when(activations.deactivateByMembership(professor, course, "PROFESSOR_READ_ONLY")).thenReturn(1, 0);
    String body = assigned("PROFESSOR_READ_ONLY");

    listener.onMessage(body, "key", headers);
    listener.onMessage(body, "key", headers);

    verify(activations, org.mockito.Mockito.times(2)).deactivateByMembership(professor, course, "PROFESSOR_READ_ONLY");
    verifyNoInteractions(dead);
  }

  @Test
  void otherAndMalformedEventsAreIgnored() {
    listener.onMessage("{", null, headers);
    listener.onMessage("{\"event_type\":\"COURSE_COHORT_AI_TOGGLED\"}", null, headers);
    verifyNoInteractions(activations, dead, ownership);
  }

  @Test
  void invalidEventsAreDeadLetteredWithoutTouchingActivations() {
    String valid = assigned("PROFESSOR_READ_ONLY");
    listener.onMessage(valid, "key", Map.of());
    Map<String, Object> contradictory = new java.util.HashMap<>(headers);
    contradictory.put("organization_id", UUID.randomUUID().toString());
    listener.onMessage(valid, "key", contradictory);
    listener.onMessage(event("PROFESSOR_UNASSIGNED", "{\"course_cohort_id\":\"bad\",\"professor_id\":\"" + professor
        + "\"}"), "key", headers);
    listener.onMessage(event("PROFESSOR_UNASSIGNED", "{\"course_cohort_id\":\"" + course + "\"}"), "key", headers);
    verify(dead, org.mockito.Mockito.times(4)).send(eq(KafkaTopics.COURSES_EVENTS), eq("key"), any(), any());
    verify(activations, never()).deactivateByMembership(any(), any(), any());
  }

  @Test
  void aCourseTheOrganizationDoesNotOwnIsDeadLetteredAndUnverifiableOwnershipRetries() {
    when(ownership.claim(any(), eq(course)))
        .thenThrow(new EventCourseOwnership.MissingOrganizationException("no es dueña"))
        .thenThrow(new EventCourseOwnership.OwnershipUnavailableException("Cursos no responde"));

    listener.onMessage(assigned("PROFESSOR_READ_ONLY"), "key", headers);
    verify(dead).send(eq(KafkaTopics.COURSES_EVENTS), eq("key"), any(), eq("no es dueña"));

    assertThatThrownBy(() -> listener.onMessage(assigned("PROFESSOR_READ_ONLY"), "key", headers))
        .isInstanceOf(EventCourseOwnership.OwnershipUnavailableException.class);
    verify(activations, never()).deactivateByMembership(any(), any(), any());
  }
}
