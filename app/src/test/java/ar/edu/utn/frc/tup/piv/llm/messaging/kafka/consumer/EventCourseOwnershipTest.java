package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort.Ownership;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventCourseOwnershipTest {

  private static final UUID COURSE = UUID.fromString("5a0c0000-0000-4000-8000-000000000001");
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final CourseOrganizationRegistry registry = mock(CourseOrganizationRegistry.class);
  private final CourseOwnershipPort ownership = mock(CourseOwnershipPort.class);
  private final EventCourseOwnership gate = new EventCourseOwnership(registry, ownership);

  private static JsonNode envelope(String organizationId) throws Exception {
    String member = organizationId == null ? "" : ",\"organization_id\":\"" + organizationId + "\"";
    return MAPPER.readTree("{\"event_id\":\"" + UUID.randomUUID() + "\"" + member + "}");
  }

  @Test
  void claimsTheCourseForTheOrganizationTheOwnerConfirms() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, TestOrganization.ID)).thenReturn(Ownership.OWNED);
    when(registry.claim(COURSE, TestOrganization.ID)).thenReturn(TestOrganization.ID);

    assertThat(gate.claim(envelope(TestOrganization.ID.toString()), COURSE))
        .isEqualTo(TestOrganization.ID);

    verify(ownership).verify(COURSE, TestOrganization.ID);
    verify(registry).claim(COURSE, TestOrganization.ID);
  }

  @Test
  void aKnownOwnerDoesNotCallCoursesAgain() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.of(TestOrganization.ID));

    assertThatCode(() -> gate.claim(envelope(TestOrganization.ID.toString()), COURSE))
        .doesNotThrowAnyException();

    verifyNoInteractions(ownership);
  }

  @Test
  void anEventThatOnlyNamesAnUnknownCourseCannotClaimIt() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, TestOrganization.ID)).thenReturn(Ownership.NOT_OWNED);

    assertThatThrownBy(() -> gate.claim(envelope(TestOrganization.ID.toString()), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);
    verify(registry, org.mockito.Mockito.never()).claim(COURSE, TestOrganization.ID);
  }

  @Test
  void anEventWithoutOrganizationIsRefusedAndNothingIsClaimed() throws Exception {
    assertThatThrownBy(() -> gate.claim(envelope(null), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);
    assertThatThrownBy(() -> gate.claim(envelope("  "), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);
    assertThatThrownBy(() -> gate.claim(null, COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);

    verifyNoInteractions(registry);
    verifyNoInteractions(ownership);
  }

  @Test
  void anEventWithAMalformedOrganizationIsRefused() throws Exception {
    assertThatThrownBy(() -> gate.claim(envelope("not-a-uuid"), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);

    verifyNoInteractions(registry);
    verifyNoInteractions(ownership);
  }

  @Test
  void anEventOfAnotherOrganizationThanTheOwnerIsRefused() throws Exception {
    UUID owner = UUID.randomUUID();
    when(registry.find(COURSE)).thenReturn(Optional.of(owner));

    assertThatThrownBy(() -> gate.claim(envelope(TestOrganization.ID.toString()), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);
    verifyNoInteractions(ownership);
  }

  @Test
  void aCoursesOutageAsksForARetryInsteadOfDiscardingTheEvent() throws Exception {
    when(registry.find(COURSE)).thenReturn(Optional.empty());
    when(ownership.verify(COURSE, TestOrganization.ID)).thenReturn(Ownership.UNAVAILABLE);

    assertThatThrownBy(() -> gate.claim(envelope(TestOrganization.ID.toString()), COURSE))
        .isInstanceOf(EventCourseOwnership.OwnershipUnavailableException.class);
    verify(registry, org.mockito.Mockito.never()).claim(COURSE, TestOrganization.ID);
  }
}
