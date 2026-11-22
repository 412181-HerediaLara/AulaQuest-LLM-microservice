package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Espera por llamada del generador: 2 min por defecto, de 10 s a 10 min. */
class GeneratorCallPropertiesTest {
  @Test
  void defaultsToTwoMinutes() {
    assertThat(GeneratorCallProperties.defaults().callTimeout()).isEqualTo(Duration.ofMinutes(2));
  }

  @Test
  void acceptsTheWholeRange() {
    assertThat(new GeneratorCallProperties(Duration.ofSeconds(10)).callTimeout()).isEqualTo(Duration.ofSeconds(10));
    assertThat(new GeneratorCallProperties(Duration.ofMinutes(10)).callTimeout()).isEqualTo(Duration.ofMinutes(10));
  }

  @Test
  void rejectsValuesOutsideTheRange() {
    assertThatThrownBy(() -> new GeneratorCallProperties(Duration.ofSeconds(9)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new GeneratorCallProperties(Duration.ofMinutes(10).plusSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new GeneratorCallProperties(null)).isInstanceOf(IllegalArgumentException.class);
  }
}
