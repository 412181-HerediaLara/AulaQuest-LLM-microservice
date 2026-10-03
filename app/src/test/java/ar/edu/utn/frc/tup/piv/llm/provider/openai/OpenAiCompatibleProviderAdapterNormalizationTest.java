package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.assertThat;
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
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Verifica la frontera real de inferencia con un modelo SDK simulado. */
class OpenAiCompatibleProviderAdapterNormalizationTest extends ProviderNormalizationContract {
  @Test
  void tutorDisablesSdkRetriesWithoutChangingLegacyDefault() {
    try (var sdk = mockStatic(OpenAiChatModel.class)) {
      var builder = mock(OpenAiChatModel.OpenAiChatModelBuilder.class, RETURNS_SELF);
      var model = mock(OpenAiChatModel.class);
      sdk.when(OpenAiChatModel::builder).thenReturn(builder);
      when(builder.build()).thenReturn(model);
      var adapter = new OpenAiCompatibleProviderAdapter(new ObjectMapper());
      var material = credential(Map.of("apiKey", "synthetic-test-key"));
      adapter.invoke(material, invocation());
      verify(builder, never()).maxRetries(0);
      adapter.invoke(material, new ProviderInvocation("synthetic-model", PRIVATE_MARKER,
          invocation().settings(), Duration.ofMillis(100), null, false));
      verify(builder).maxRetries(0);
    }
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
    try (var sdk = mockStatic(OpenAiChatModel.class)) {
      var builder = mock(OpenAiChatModel.OpenAiChatModelBuilder.class, RETURNS_SELF);
      var model = mock(OpenAiChatModel.class);
      sdk.when(OpenAiChatModel::builder).thenReturn(builder);
      when(builder.build()).thenReturn(model);
      when(model.chat(PRIVATE_MARKER)).thenThrow(cause);
      var adapter = new OpenAiCompatibleProviderAdapter(new ObjectMapper());
      return catchThrowableOfType(() -> adapter.invoke(credential(Map.of("apiKey", "synthetic-test-key")), invocation()),
          ProviderException.class);
    }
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
