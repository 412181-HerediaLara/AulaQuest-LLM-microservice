package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pruebas unitarias para el control de tope de regeneraciones por pregunta (máx 3, D7, D16).
 */
class RegenerationLimitTest {

  @Test
  @DisplayName("Límite inicial comienza en 0 y permite 3 regeneraciones")
  void initialLimitAllowsThreeRegenerations() {
    RegenerationLimit limit = RegenerationLimit.initial();

    assertThat(limit.used()).isZero();
    assertThat(limit.left()).isEqualTo(3);
    assertThat(limit.canRegenerate()).isTrue();
  }

  @Test
  @DisplayName("Incrementa sucesivamente hasta alcanzar el tope de 3")
  void incrementsUntilLimitReached() {
    RegenerationLimit limit0 = RegenerationLimit.of(0);
    RegenerationLimit limit1 = limit0.increment();
    RegenerationLimit limit2 = limit1.increment();
    RegenerationLimit limit3 = limit2.increment();

    assertThat(limit1.used()).isEqualTo(1);
    assertThat(limit1.left()).isEqualTo(2);

    assertThat(limit2.used()).isEqualTo(2);
    assertThat(limit2.left()).isEqualTo(1);

    assertThat(limit3.used()).isEqualTo(3);
    assertThat(limit3.left()).isZero();
    assertThat(limit3.canRegenerate()).isFalse();

    assertThatThrownBy(limit3::increment)
        .isInstanceOf(RegenerationLimitReachedException.class)
        .satisfies(e -> assertThat(((RegenerationLimitReachedException) e).limit()).isEqualTo(3));
  }

  @Test
  @DisplayName("Valida rango admisible de regeneraciones en construcción")
  void validatesBounds() {
    assertThatThrownBy(() -> new RegenerationLimit(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new RegenerationLimit(4))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
