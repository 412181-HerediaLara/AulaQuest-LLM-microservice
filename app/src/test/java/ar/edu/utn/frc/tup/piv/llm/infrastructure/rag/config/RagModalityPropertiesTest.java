package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import org.junit.jupiter.api.Test;

/** LLM-EP09-H10 (T9): propiedades de la modalidad de recuperación. */
class RagModalityPropertiesTest {

  @Test
  void defaultsToConIaWithoutFallbackOverride() {
    RagModalityProperties properties = new RagModalityProperties(null, null);

    assertThat(properties.mode()).isEqualTo("con-ia");
    assertThat(properties.resolvedModality()).isEqualTo(RagModality.CON_IA);
    assertThat(properties.fallbackEnabledOrDefault()).isTrue();
  }

  @Test
  void resolvesSinIa() {
    assertThat(new RagModalityProperties("sin-ia", null).resolvedModality())
        .isEqualTo(RagModality.SIN_IA);
  }

  @Test
  void honorsExplicitFallbackFlag() {
    assertThat(new RagModalityProperties("con-ia", false).fallbackEnabledOrDefault()).isFalse();
    assertThat(new RagModalityProperties("con-ia", true).fallbackEnabledOrDefault()).isTrue();
  }

  @Test
  void rejectsAnInvalidModeEarly() {
    assertThatThrownBy(() -> new RagModalityProperties("híbrido", null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
