package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Verifica el predicado unico de reconocimiento de Jev y la constante KIND. */
class DecisionModelsTest {

  @Test
  void kindConstantIsDecision() {
    assertThat(DecisionModels.KIND).isEqualTo("decision");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "typesafe/jev-1.13",
      " TypeSafe/Jev-2 ",
      "typesafe/jev",
      "TYPESAFE/JEV-3.0",
      "typesafe/jev-latest"
  })
  void jevModelsAreRecognised(String modelId) {
    assertThat(DecisionModels.isDecision(modelId)).isTrue();
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {
      "openai/gpt-oss-20b",
      "typesafe/other-model",
      "safe/jev-1.0",
      "  ",
      "chat-jev"
  })
  void nonJevModelsAreNotRecognised(String modelId) {
    assertThat(DecisionModels.isDecision(modelId)).isFalse();
  }

  @Test
  void isNotInstantiable() {
    var constructors = DecisionModels.class.getDeclaredConstructors();
    assertThat(constructors).hasSize(1);
    assertThat(constructors[0].canAccess(null)).isFalse();
  }
}
