package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ReasonTextTest {

  @Test
  void aRequiredReasonIsTrimmed() {
    assertThat(ReasonText.required("  Recarga  ")).isEqualTo("Recarga");
  }

  @Test
  void aRequiredReasonCannotBeMissing() {
    assertThatThrownBy(() -> ReasonText.required(null))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .hasMessageContaining("obligatorio");
    assertThatThrownBy(() -> ReasonText.required("   "))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void anOptionalReasonMayBeMissing() {
    assertThat(ReasonText.optional(null)).isNull();
    assertThat(ReasonText.optional("  ")).isNull();
    assertThat(ReasonText.optional(" ok ")).isEqualTo("ok");
  }

  @Test
  void aReasonOf500CharactersFitsAndOneMoreDoesNot() {
    assertThat(ReasonText.optional("x".repeat(500))).hasSize(500);
    assertThatThrownBy(() -> ReasonText.optional("x".repeat(501)))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .hasMessageContaining("500");
  }
}
