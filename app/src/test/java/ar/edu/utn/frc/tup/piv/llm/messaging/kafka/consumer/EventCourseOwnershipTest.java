package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseOrganizationRegistry;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EventCourseOwnershipTest {

  private static final UUID COURSE = UUID.fromString("5a0c0000-0000-4000-8000-000000000001");
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final CourseOrganizationRegistry registry = mock(CourseOrganizationRegistry.class);
  private final EventCourseOwnership ownership = new EventCourseOwnership(registry);

  private static JsonNode envelope(String organizationId) throws Exception {
    String member = organizationId == null ? "" : ",\"organization_id\":\"" + organizationId + "\"";
    return MAPPER.readTree("{\"event_id\":\"" + UUID.randomUUID() + "\"" + member + "}");
  }

  @Test
  void claimsTheCourseForTheOrganizationOfTheEnvelope() throws Exception {
    when(registry.claim(COURSE, TestOrganization.ID)).thenReturn(TestOrganization.ID);

    assertThatCode(() -> ownership.claim(envelope(TestOrganization.ID.toString()), COURSE))
        .doesNotThrowAnyException();

    verify(registry).claim(COURSE, TestOrganization.ID);
  }

  @Test
  void anEventWithoutOrganizationIsRefusedAndNothingIsClaimed() throws Exception {
    assertThatThrownBy(() -> ownership.claim(envelope(null), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);
    assertThatThrownBy(() -> ownership.claim(envelope("  "), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);
    assertThatThrownBy(() -> ownership.claim(null, COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);

    verifyNoInteractions(registry);
  }

  @Test
  void anEventWithAMalformedOrganizationIsRefused() throws Exception {
    assertThatThrownBy(() -> ownership.claim(envelope("not-a-uuid"), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);

    verifyNoInteractions(registry);
  }

  @Test
  void anEventOfAnotherOrganizationThanTheOwnerIsRefused() throws Exception {
    UUID owner = UUID.randomUUID();
    when(registry.claim(COURSE, TestOrganization.ID)).thenReturn(owner);

    assertThatThrownBy(() -> ownership.claim(envelope(TestOrganization.ID.toString()), COURSE))
        .isInstanceOf(EventCourseOwnership.MissingOrganizationException.class);
  }
}
