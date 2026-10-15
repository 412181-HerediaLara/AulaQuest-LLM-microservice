package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class OnnxLocalAutoConfigurationTest {
  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner()
          .withConfiguration(AutoConfigurations.of(OnnxLocalAutoConfiguration.class));

  @Test
  void doesNotLoadAnyModelByDefault() {
    contextRunner.run(context -> assertThat(context).doesNotHaveBean(AiProviderAdapter.class));
  }

  @Test
  void failsAtStartupWhenEnabledWithoutModelFiles() {
    contextRunner
        .withPropertyValues("llm.provider.onnx-local.enabled=true")
        .run(context -> assertThat(context)
            .hasFailed()
            .getFailure()
            .rootCause()
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("llm.provider.onnx-local.model-path"));
  }

  @Test
  void aThreadCapStillRequiresTheModelFiles() {
    contextRunner
        .withPropertyValues(
            "llm.provider.onnx-local.enabled=true", "llm.provider.onnx-local.threads=2")
        .run(context -> assertThat(context)
            .hasFailed()
            .getFailure()
            .rootCause()
            .hasMessageContaining("llm.provider.onnx-local.model-path"));
  }

  @Test
  void aThreadCapOnAFileThatIsNotAModelFailsAtStartup() {
    contextRunner
        .withPropertyValues(
            "llm.provider.onnx-local.enabled=true",
            "llm.provider.onnx-local.threads=2",
            "llm.provider.onnx-local.model-path=pom.xml",
            "llm.provider.onnx-local.tokenizer-path=pom.xml")
        .run(context -> assertThat(context)
            .hasFailed()
            .getFailure()
            .rootCause()
            .isInstanceOf(ai.onnxruntime.OrtException.class));
  }

  @Test
  void failsAtStartupWhenTheTokenizerIsMissing() {
    contextRunner
        .withPropertyValues(
            "llm.provider.onnx-local.enabled=true",
            "llm.provider.onnx-local.model-path=pom.xml",
            "llm.provider.onnx-local.tokenizer-path=/no/existe/tokenizer.json")
        .run(context -> assertThat(context)
            .hasFailed()
            .getFailure()
            .rootCause()
            .hasMessageContaining("llm.provider.onnx-local.tokenizer-path"));
  }
}
