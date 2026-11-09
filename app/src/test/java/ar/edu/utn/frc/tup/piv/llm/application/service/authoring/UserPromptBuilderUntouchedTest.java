package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Comparar con la plantilla nunca rompe una confirmación que antes andaba. */
class UserPromptBuilderUntouchedTest {
  private static final List<DimensionDraft> DIMENSIONS =
      List.of(new DimensionDraft("autonomia", "Autonomía", new BigDecimal("100"), "Razona antes de pedir ayuda"));

  @Test
  void aTextEqualToTheTemplateIsUntouched() {
    assertThat(UserPromptBuilder.untouched(UserPromptBuilder.build(DIMENSIONS, 3), DIMENSIONS, 3)).isTrue();
  }

  @Test
  void anotherTextIsNotUntouched() {
    assertThat(UserPromptBuilder.untouched("Otro texto", DIMENSIONS, 3)).isFalse();
  }

  @Test
  void aTemplateThatCannotBeBuiltIsNotUntouchedInsteadOfFailing() {
    var withControl = List.of(new DimensionDraft("autonomia", "Auto\u0007nomía", new BigDecimal("100"), "Razona"));

    assertThat(UserPromptBuilder.untouched("Otro texto", withControl, 3)).isFalse();
    assertThat(UserPromptBuilder.untouched("Otro texto", DIMENSIONS, 9)).isFalse();
  }
}
