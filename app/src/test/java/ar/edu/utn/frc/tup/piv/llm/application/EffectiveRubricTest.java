package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubric;
import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension.Origin;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricKind;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EffectiveRubricTest {

  private static EffectiveDimension dimension(String key, String weight) {
    return new EffectiveDimension(
        key, "Etiqueta " + key, "criterio", null, new BigDecimal(weight), Origin.OVERLAY);
  }

  private static EffectiveRubric rubricWith(String key) {
    return new EffectiveRubric(
        UUID.randomUUID(),
        RubricKind.MODULAR_CUSTOM,
        List.of(dimension(key, "50"), dimension("design", "50")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"confidence", "justification", "Confidence", " JUSTIFICATION "})
  void rejectsTheKeysTheEvaluatorJsonReservesForItself(String reservedKey) {
    assertThatThrownBy(() -> rubricWith(reservedKey))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("reservada");
  }

  @Test
  void keepsAcceptingKeysThatMerelyContainAReservedWord() {
    var rubric = rubricWith("confidence_interval");

    assertThat(rubric.keys()).containsExactlyInAnyOrder("confidence_interval", "design");
  }
}
