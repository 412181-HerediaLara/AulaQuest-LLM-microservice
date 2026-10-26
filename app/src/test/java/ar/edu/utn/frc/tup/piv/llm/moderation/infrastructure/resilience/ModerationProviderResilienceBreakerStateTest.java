package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

/** El panel del Round Robin lee el estado por nombre, igual con el breaker anterior que con el del gateway. */
class ModerationProviderResilienceBreakerStateTest {

  @Test
  void exposesTheBreakerStateByName() {
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(300, 2, 50, 30000, new SimpleMeterRegistry());
    assertThat(resilience.breakerState("omni-moderation")).isEqualTo("CLOSED");

    for (int i = 0; i < 2; i++) {
      resilience.execute("omni-moderation", () -> {
        throw new IllegalStateException("down");
      });
    }

    assertThat(resilience.breakerState("omni-moderation")).isEqualTo("OPEN");
  }
}
