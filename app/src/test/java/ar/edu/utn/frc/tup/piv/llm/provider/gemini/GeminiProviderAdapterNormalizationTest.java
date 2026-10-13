package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.provider.ProviderNormalizationContract;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Verifica la frontera real de inferencia con un modelo SDK simulado. */
class GeminiProviderAdapterNormalizationTest extends ProviderNormalizationContract {
  @Test
  void tutorDisablesSdkRetriesWithoutChangingLegacyDefault() {
    try (var sdk = mockStatic(GoogleAiGeminiChatModel.class)) {
      var builder = mock(GoogleAiGeminiChatModel.GoogleAiGeminiChatModelBuilder.class, RETURNS_SELF);
      var model = mock(GoogleAiGeminiChatModel.class);
      sdk.when(GoogleAiGeminiChatModel::builder).thenReturn(builder);
      when(builder.build()).thenReturn(model);
      var adapter = new GeminiProviderAdapter(new ObjectMapper());
      var material = credential(Map.of("apiKey", "synthetic-test-key"));
      adapter.invoke(material, invocation());
      verify(builder, never()).maxRetries(0);
      adapter.invoke(material, new ProviderInvocation("synthetic-model", PRIVATE_MARKER,
          invocation().settings(), Duration.ofMillis(100), null, false));
      verify(builder).maxRetries(0);
    }
  }

  @Override
  protected ProviderException invokeFailure(RuntimeException cause) {
    try (var sdk = mockStatic(GoogleAiGeminiChatModel.class)) {
      var builder = mock(GoogleAiGeminiChatModel.GoogleAiGeminiChatModelBuilder.class, RETURNS_SELF);
      var model = mock(GoogleAiGeminiChatModel.class);
      sdk.when(GoogleAiGeminiChatModel::builder).thenReturn(builder);
      when(builder.build()).thenReturn(model);
      when(model.chat(PRIVATE_MARKER)).thenThrow(cause);
      var adapter = new GeminiProviderAdapter(new ObjectMapper());
      return catchThrowableOfType(() -> adapter.invoke(credential(Map.of("apiKey", "synthetic-test-key")), invocation()),
          ProviderException.class);
    }
  }

  @Override
  protected ProviderException invalidConfiguration() {
    var adapter = new GeminiProviderAdapter(new ObjectMapper());
    return catchThrowableOfType(() -> adapter.invoke(credential(Map.of()), invocation()), ProviderException.class);
  }

  private ProviderCredentialMaterial credential(Map<String, String> secrets) {
    return new ProviderCredentialMaterial("gemini", Map.of(), secrets);
  }

  private ProviderInvocation invocation() {
    return new ProviderInvocation("synthetic-model", PRIVATE_MARKER,
        new InferenceSettings("test", null, null, null, null, false, 32), Duration.ofMillis(100));
  }
}
