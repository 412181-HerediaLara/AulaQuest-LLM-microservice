package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.toxicity.OnnxToxicityAutoConfiguration;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** El proveedor de toxicidad llega al registro de la aplicación desde el classpath. */
class OnnxToxicityProviderRegistrationTest {

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withBean(ObjectMapper.class, ObjectMapper::new)
      .withConfiguration(AutoConfigurations.of(OnnxToxicityAutoConfiguration.class));

  @Test
  void theRegistryExposesTheProviderWithItsCredentialFields() {
    runner.run(context -> {
      var registry = new ProviderRegistry(context.getBeansOfType(AiProviderAdapter.class).values().stream().toList());

      assertThat(registry.descriptors()).extracting(ProviderDescriptor::key).containsExactly("onnx-toxicity");
      assertThat(registry.required("onnx-toxicity").descriptor().credentialFields())
          .extracting(field -> field.key() + ":" + field.secret())
          .containsExactlyInAnyOrder("baseUrl:false", "apiKey:true");
    });
  }

  @Test
  void theRegistryOnlyOffersTheToxicityModelAndNeverEmbeddings() {
    runner.run(context -> {
      var adapter = context.getBean(AiProviderAdapter.class);

      assertThat(adapter.isRegistrable(Map.of("baseUrl", "https://x.example.com"), "multilingual-toxicity-small"))
          .isTrue();
      assertThat(adapter.isRegistrable(Map.of("baseUrl", "https://x.example.com"), "gpt-4o")).isFalse();
      assertThat(adapter.registersEmbeddings(Map.of("baseUrl", "https://x.example.com"))).isFalse();
    });
  }
}
