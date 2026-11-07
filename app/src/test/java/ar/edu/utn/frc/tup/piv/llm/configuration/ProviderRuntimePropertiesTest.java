package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.junit.jupiter.api.DisplayName;

class ProviderRuntimePropertiesTest {

  @Test
  @DisplayName("el valor por omisión de tokens de salida es 512")
  void defaultMaxOutputTokensIs512() {
    var properties = new ProviderRuntimeProperties(512);
    assertThat(properties.defaultMaxOutputTokens()).isEqualTo(512);
  }

  @Test
  @DisplayName("el fallback constante vale 512")
  void fallbackConstantIs512() {
    assertThat(ProviderRuntimeProperties.FALLBACK_DEFAULT_MAX_OUTPUT_TOKENS).isEqualTo(512);
  }

  @Test
  @DisplayName("se acepta un valor personalizado")
  void customValueIsAccepted() {
    var properties = new ProviderRuntimeProperties(1024);
    assertThat(properties.defaultMaxOutputTokens()).isEqualTo(1024);
  }

  @ParameterizedTest
  @ValueSource(strings = {"0", "-1"})
  @DisplayName("un tope de tokens menor a 1 impide el arranque")
  void rejectsNonPositiveMaxOutputTokens(String value) {
    new ApplicationContextRunner()
        .withUserConfiguration(ProviderRuntimeConfiguration.class)
        .withPropertyValues("llm.providers.runtime.default-max-output-tokens=" + value)
        .run(context -> assertThat(context).hasFailed());
  }
}
