package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ApplyRequiredResourceEventUseCase.ApplyOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryDeduplication;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryRegistry;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResourceEventData;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ApplyRequiredResourceEventUseCaseTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final String EVENT_TYPE = "REQUIRED_RESOURCE_CHANGED";
  private InMemoryRegistry registry;
  private InMemoryDeduplication deduplication;
  private ApplyRequiredResourceEventUseCase useCase;

  @BeforeEach
  void setUp() {
    registry = new InMemoryRegistry();
    deduplication = new InMemoryDeduplication();
    useCase = new ApplyRequiredResourceEventUseCase(registry, deduplication);
  }

  @Test
  void appliesNewEventWithSingleReservation() {
    var event = event(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 1, true, true);
    var outcome = useCase.execute(event, EVENT_TYPE, "req-1", "trace-1");

    assertThat(outcome).isEqualTo(ApplyOutcome.APPLIED);
    assertThat(registry.resources).hasSize(1);
    assertThat(registry.activity).hasSize(1);
    assertThat(deduplication.reserved).containsExactly(event.eventId());
  }

  @Test
  void duplicateEventIsIgnoredWithOneReservation() {
    var event = event(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 1, true, true);
    assertThat(useCase.execute(event, EVENT_TYPE, "req", "trace"))
        .isEqualTo(ApplyOutcome.APPLIED);
    assertThat(useCase.execute(event, EVENT_TYPE, "req", "trace"))
        .isEqualTo(ApplyOutcome.DUPLICATE);

    assertThat(registry.resources).hasSize(1);
    assertThat(registry.activity).hasSize(1);
    assertThat(deduplication.reserved).hasSize(1);
  }

  @Test
  void sameVersionDivergentPayloadIsConflictWithoutReservation() {
    assertThat(useCase.execute(
        event(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 1, true, true), EVENT_TYPE, "r",
        "t")).isEqualTo(ApplyOutcome.APPLIED);

    var conflicting = event(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 1, false, true);
    assertThat(useCase.execute(conflicting, EVENT_TYPE, "r", "t"))
        .isEqualTo(ApplyOutcome.VERSION_CONFLICT);

    assertThat(deduplication.reserved).hasSize(1);
    assertThat(registry.resources.values().iterator().next().sourceActive()).isTrue();
    assertThat(registry.activity).hasSize(1);
  }

  @Test
  void sameVersionSamePayloadIsDuplicateWithoutNewReservation() {
    assertThat(useCase.execute(
        event(RequiredResource.ResourceType.COURSE, COURSE, 1, true, true), EVENT_TYPE, "r", "t"))
        .isEqualTo(ApplyOutcome.APPLIED);
    assertThat(useCase.execute(
        event(RequiredResource.ResourceType.COURSE, COURSE, 1, true, true), EVENT_TYPE, "r", "t"))
        .isEqualTo(ApplyOutcome.DUPLICATE);

    assertThat(deduplication.reserved).hasSize(1);
  }

  @Test
  void olderEventDoesNotDegradeNewerState() {
    assertThat(useCase.execute(
        event(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 2, true, true), EVENT_TYPE, "r",
        "t")).isEqualTo(ApplyOutcome.APPLIED);
    assertThat(useCase.execute(
        event(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 1, false, true), EVENT_TYPE, "r",
        "t")).isEqualTo(ApplyOutcome.DUPLICATE);

    assertThat(registry.resources.values().iterator().next().sourceVersion()).isEqualTo(2);
  }

  @Test
  void rejectsInvalidEventIdentity() {
    assertThatThrownBy(() -> useCase.execute(null, EVENT_TYPE, "r", "t"))
        .isInstanceOf(IllegalArgumentException.class);
    var event = event(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 1, true, true);
    assertThatThrownBy(() -> useCase.execute(event, " ", "r", "t"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static RequiredResourceEventData event(
      RequiredResource.ResourceType type, UUID resourceId, long version, boolean active,
      boolean requires) {
    return new RequiredResourceEventData(
        type, resourceId, COURSE, active, requires, version, UUID.randomUUID());
  }
}
