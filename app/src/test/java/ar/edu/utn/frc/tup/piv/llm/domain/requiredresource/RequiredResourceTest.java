package ar.edu.utn.frc.tup.piv.llm.domain.requiredresource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequiredResourceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");

  @Test
  void validatesIdentityAndVersion() {
    assertThatThrownBy(() -> resource(null, CHALLENGE, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> resource(RequiredResource.ResourceType.CHALLENGE, COURSE, 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> resource(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void transitionsActiveFlagAndKeepsIdOnlyProjection() {
    RequiredResource initial = resource(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, 1);
    RequiredResource inactive = initial.deactivate(NOW, UUID.randomUUID(), 2);
    RequiredResource active = inactive.reactivate(NOW.plusSeconds(1), UUID.randomUUID(), 3);

    assertThat(inactive.sourceActive()).isFalse();
    assertThat(inactive.deactivatedAt()).isEqualTo(NOW);
    assertThat(active.sourceActive()).isTrue();
    assertThat(active.reactivatedAt()).isEqualTo(NOW.plusSeconds(1));
    assertThat(active.sourceVersion()).isEqualTo(3);
  }

  @Test
  void rejectsOutOfOrderTransitions() {
    RequiredResource initial = resource(RequiredResource.ResourceType.COURSE, COURSE, 2);
    assertThatThrownBy(() -> initial.deactivate(NOW, UUID.randomUUID(), 1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> initial.deactivate(null, UUID.randomUUID(), 2))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static RequiredResource resource(RequiredResource.ResourceType type, UUID id,
      long version) {
    return new RequiredResource(UUID.randomUUID(), type, id, COURSE, true, true, version,
        UUID.randomUUID(), NOW, NOW, null, null);
  }
}
