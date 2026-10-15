package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderNormalizationContract;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.net.http.HttpRequest;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verifica el parsing de la respuesta real del proveedor sin conexión externa. */
class AnthropicProviderAdapterNormalizationTest extends ProviderNormalizationContract {
  @Test
  void extractsProviderReportedModelVersion() {
    var adapter = new AnthropicProviderAdapter(new ObjectMapper(), request ->
        "{\"model\":\" reported-model-v3 \",\"content\":[{\"type\":\"text\",\"text\":\"ok\"}],\"usage\":{\"input_tokens\":2,\"output_tokens\":1}}");
    var reply = adapter.invoke(credential(Map.of("apiKey", "synthetic-test-key")), invocation());
    assertThat(reply.providerFingerprint()).isEqualTo("reported-model-v3");
  }

  @Override
  protected ProviderException invokeFailure(RuntimeException cause) {
    var adapter = new AnthropicProviderAdapter(new ObjectMapper(), (HttpRequest request) -> {
      throw cause;
    });
    return catchThrowableOfType(() -> adapter.invoke(credential(Map.of("apiKey", "synthetic-test-key")), invocation()),
        ProviderException.class);
  }

  @Override
  protected ProviderException invalidConfiguration() {
    var adapter = new AnthropicProviderAdapter(new ObjectMapper());
    return catchThrowableOfType(() -> adapter.invoke(credential(Map.of()), invocation()), ProviderException.class);
  }

  private ProviderCredentialMaterial credential(Map<String, String> secrets) {
    return new ProviderCredentialMaterial("anthropic", Map.of(), secrets);
  }

  private ProviderInvocation invocation() {
    return new ProviderInvocation("synthetic-model", PRIVATE_MARKER,
        new InferenceSettings("test", null, null, null, null, false, 32), Duration.ofMillis(100));
  }
}
