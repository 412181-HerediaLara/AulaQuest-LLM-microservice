package ar.edu.utn.frc.tup.piv.llm.provider.toxicity;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** El proveedor se registra solo, sin propiedades ni archivos de modelo. */
class OnnxToxicityAutoConfigurationTest {

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withBean(ObjectMapper.class, ObjectMapper::new)
      .withConfiguration(AutoConfigurations.of(OnnxToxicityAutoConfiguration.class));

  @Test
  void registersTheProviderAsAnAiProviderAdapter() {
    runner.run(context -> {
      assertThat(context).hasSingleBean(AiProviderAdapter.class);
      assertThat(context.getBean(AiProviderAdapter.class).descriptor().key()).isEqualTo("onnx-toxicity");
    });
  }

  @Test
  void isListedInTheAutoConfigurationImports() throws Exception {
    try (var in = getClass().getResourceAsStream(
        "/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")) {
      assertThat(new String(in.readAllBytes()))
          .contains("ar.edu.utn.frc.tup.piv.llm.provider.toxicity.OnnxToxicityAutoConfiguration");
    }
  }
}
