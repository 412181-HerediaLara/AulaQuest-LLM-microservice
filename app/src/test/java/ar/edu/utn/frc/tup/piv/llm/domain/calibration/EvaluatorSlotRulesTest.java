package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

class EvaluatorSlotRulesTest {

  @Test
  @DisplayName("el slot mínimo permitido es 1")
  void minCandidateSlotIsOne() {
    assertThat(EvaluatorSlotRules.MIN_CANDIDATE_SLOT).isEqualTo(1);
  }

  @Test
  @DisplayName("el slot máximo permitido es 3")
  void maxCandidateSlotIsThree() {
    assertThat(EvaluatorSlotRules.MAX_CANDIDATE_SLOT).isEqualTo(3);
  }

  @Test
  @DisplayName("la clase de utilidad no es instanciable (constructor privado)")
  void utilityClassNotInstantiable() throws Exception {
    Constructor<?> constructor = EvaluatorSlotRules.class.getDeclaredConstructor();
    assertThat(Modifier.isPrivate(constructor.getModifiers())).isTrue();
  }
}
