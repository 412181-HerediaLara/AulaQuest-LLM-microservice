package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import static org.assertj.core.api.Assertions.assertThat;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

class GoldenSetRulesTest {

  @Test
  @DisplayName("el mínimo de casos del golden set es 3")
  void minGoldenSetCasesIsThree() {
    assertThat(GoldenSetRules.MIN_GOLDEN_SET_CASES).isEqualTo(3);
  }

  @Test
  @DisplayName("la clase de utilidad no es instanciable (constructor privado)")
  void utilityClassNotInstantiable() throws Exception {
    Constructor<?> constructor = GoldenSetRules.class.getDeclaredConstructor();
    assertThat(Modifier.isPrivate(constructor.getModifiers())).isTrue();
  }
}
