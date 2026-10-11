package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class RealProducerMembershipGuardTest {

  private final GenerationJobConfiguration configuration = new GenerationJobConfiguration();

  @Test
  void startsWithRealProducerWhenMembershipControlIsOn() {
    assertThat(configuration.realProducerMembershipGuard(true)).isNotNull();
  }

  @Test
  void refusesToStartWithRealProducerAndMembershipControlOff() {
    assertThatThrownBy(() -> configuration.realProducerMembershipGuard(false))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("producer=real")
        .hasMessageContaining("require-membership=true");
  }
}
