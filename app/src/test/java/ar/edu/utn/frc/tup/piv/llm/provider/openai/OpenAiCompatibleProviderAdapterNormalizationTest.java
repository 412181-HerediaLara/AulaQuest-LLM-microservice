package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderNormalizationContract;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.net.http.HttpRequest;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Verifica la frontera real de inferencia con un modelo SDK simulado. */
class OpenAiCompatibleProviderAdapterNormalizationTest extends ProviderNormalizationContract {
  @Test
  void extractsProviderFingerprintFromSuccessfulChatCompletion() {
    var capturedRequest = new AtomicReference<HttpRequest>();
    var adapter = new OpenAiCompatibleProviderAdapter(new ObjectMapper(), request -> {
      capturedRequest.set(request);
      return "{\"system_fingerprint\":\" fp-live-7 \",\"choices\":[{\"message\":{\"content\":\"ok\"}}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2}}";
    });
    var reply = adapter.invoke(credential(Map.of("apiKey", "synthetic-test-key")), invocation());
    assertThat(reply.providerFingerprint()).isEqualTo("fp-live-7");
    assertThat(reply.inputTokens()).isEqualTo(3);
    assertThat(reply.outputTokens()).isEqualTo(2);
    assertThat(capturedRequest.get().uri().toString())
        .isEqualTo("https://provider.invalid/v1/chat/completions");
    assertThat(capturedRequest.get().timeout()).contains(Duration.ofMillis(100));
    assertThat(capturedRequest.get().headers().firstValue("Authorization"))
        .contains("Bearer synthetic-test-key");
    assertThat(capturedRequest.get().headers().firstValue("Content-Type"))
        .contains("application/json");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "http://192.0.2.1", "https://[malformed"})
  void invalidBaseUrlHasSafeConfigurationFailure(String baseUrl) {
    var adapter = new OpenAiCompatibleProviderAdapter(new ObjectMapper());
    var credential = new ProviderCredentialMaterial("openai-compatible", Map.of("baseUrl", baseUrl), Map.of());
    var failure = catchThrowableOfType(() -> adapter.invoke(credential, invocation()), ProviderException.class);
    assertThat(failure.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
    assertThat(failure.code()).isEqualTo("INVALID_CONFIGURATION");
    assertThat(failure.metadata().httpStatus()).isNull();
    assertThat(failure.getMessage()).isEqualTo("baseUrl debe ser una URL HTTPS válida");
    if (baseUrl.contains("[")) {
      assertThat(failure.getCause()).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Override
  protected ProviderException invokeFailure(RuntimeException cause) {
    var adapter = new OpenAiCompatibleProviderAdapter(new ObjectMapper(), (HttpRequest request) -> {
      throw cause;
    });
    return catchThrowableOfType(() -> adapter.invoke(credential(Map.of("apiKey", "synthetic-test-key")), invocation()),
        ProviderException.class);
  }

  @Override
  protected ProviderException invalidConfiguration() {
    var adapter = new OpenAiCompatibleProviderAdapter(new ObjectMapper());
    return catchThrowableOfType(() -> adapter.invoke(credential(Map.of()), invocation()), ProviderException.class);
  }

  private ProviderCredentialMaterial credential(Map<String, String> secrets) {
    return new ProviderCredentialMaterial("openai-compatible", Map.of("baseUrl", "https://provider.invalid"), secrets);
  }

  private ProviderInvocation invocation() {
    return new ProviderInvocation("synthetic-model", PRIVATE_MARKER,
        new InferenceSettings("test", null, null, null, null, false, 32), Duration.ofMillis(100));
  }
}
