package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** HU 10087: las URLs de proveedor tienen que ser públicas, al guardar y al conectar (SSRF). */
class ProviderEndpointGuardTest {

  private static ProviderCredentialMaterial withUrl(String url) {
    return new ProviderCredentialMaterial("openai-compatible", Map.of("baseUrl", url), Map.of("apiKey", "gsk_x"));
  }

  private static void assertInternal(Runnable call) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(ProviderException.class, e -> {
          assertThat(e.code()).isEqualTo("INVALID_CONFIGURATION");
          assertThat(e.getMessage()).isEqualTo(ProviderEndpointGuard.INTERNAL_ADDRESS);
          assertThat(e.category()).isEqualTo(ProviderFailureCategory.INVALID_CONFIGURATION);
        });
  }

  @Test
  void internalLoopbackAndCloudMetadataAddressesAreRejected() {
    var guard = ProviderEndpointGuard.strict();

    for (String url : List.of(
        "https://127.0.0.1/v1", "http://localhost:11434/v1", "https://10.0.0.5/v1", "https://192.168.1.10",
        "https://172.16.0.1/v1", "https://169.254.169.254/latest/meta-data", "https://[::1]/v1",
        "HTTPS://100.64.0.1/v1")) {
      assertInternal(() -> guard.check(withUrl(url)));
    }
  }

  @Test
  void publicAddressesUnresolvableHostsAndNonUrlValuesPass() {
    var guard = ProviderEndpointGuard.strict();

    assertThatCode(() -> guard.check(withUrl("https://8.8.8.8/v1"))).doesNotThrowAnyException();
    // No resuelve: no conecta y falla después como proveedor no disponible.
    assertThatCode(() -> guard.check(withUrl("https://no-existe.invalid/v1"))).doesNotThrowAnyException();
    // La forma de la URL la valida cada adapter.
    assertThatCode(() -> guard.check(withUrl("https://mal formada/v1"))).doesNotThrowAnyException();
    assertThatCode(() -> guard.check(new ProviderCredentialMaterial(
        "anthropic", Map.of("region", "us", "note", ""), Map.of()))).doesNotThrowAnyException();
    assertThatCode(() -> guard.check(null)).doesNotThrowAnyException();
  }

  @Test
  void developmentCanAllowALocalModelServer() {
    var guard = new ProviderEndpointGuard(true);

    assertThatCode(() -> guard.check(withUrl("http://localhost:11434/v1"))).doesNotThrowAnyException();
  }

  @Test
  void theGuardRunsWhenSavingAndBeforeEveryConnection() {
    AiProviderAdapter real = mock(AiProviderAdapter.class);
    var descriptor = new ProviderDescriptor("openai-compatible", "OpenAI compatible", "1", List.of(),
        mock(ProviderCapabilities.class));
    when(real.descriptor()).thenReturn(descriptor);
    var guarded = new ProviderRegistry(List.of(real)).required("openai-compatible");
    var internal = withUrl("https://169.254.169.254/v1");
    var invocation = mock(ProviderInvocation.class);
    @SuppressWarnings("unchecked")
    Consumer<String> onDelta = mock(Consumer.class);

    assertInternal(() -> guarded.validate(internal));
    assertInternal(() -> guarded.discoverModels(internal));
    assertInternal(() -> guarded.invoke(internal, invocation));
    assertInternal(() -> guarded.stream(internal, invocation, onDelta));
    assertInternal(() -> guarded.embed(internal, mock(ProviderEmbeddingRequest.class)));

    verify(real).validate(internal);
    verify(real, never()).discoverModels(any());
    verify(real, never()).invoke(any(), any());
    verify(real, never()).stream(any(), any(), any());
    verify(real, never()).embed(any(), any());
  }

  @Test
  void aPublicProviderReachesTheRealAdapter() {
    AiProviderAdapter real = mock(AiProviderAdapter.class);
    var capabilities = mock(ProviderCapabilities.class);
    var descriptor = new ProviderDescriptor("openai-compatible", "OpenAI compatible", "1", List.of(), capabilities);
    when(real.descriptor()).thenReturn(descriptor);
    when(real.capabilitiesFor("gpt-oss-120b")).thenReturn(capabilities);
    when(real.isNonBillableLocalModel("local-model")).thenReturn(true);
    var guarded = new ProviderRegistry(List.of(real), ProviderEndpointGuard.strict()).required("openai-compatible");
    var material = withUrl("https://8.8.8.8/openai/v1");
    var invocation = mock(ProviderInvocation.class);
    var request = mock(ProviderEmbeddingRequest.class);
    var format = mock(ResponseFormat.class);
    @SuppressWarnings("unchecked")
    Consumer<String> onDelta = mock(Consumer.class);

    guarded.validate(material);
    guarded.discoverModels(material);
    guarded.invoke(material, invocation);
    guarded.invoke(material, invocation, format);
    guarded.stream(material, invocation, onDelta);
    guarded.embed(material, request);

    assertThat(guarded.descriptor()).isSameAs(descriptor);
    assertThat(guarded.capabilitiesFor("gpt-oss-120b")).isSameAs(capabilities);
    assertThat(guarded.isNonBillableLocalModel("local-model")).isTrue();
    verify(real).validate(material);
    verify(real).discoverModels(material);
    verify(real).invoke(material, invocation);
    verify(real).invoke(material, invocation, format);
    verify(real).stream(material, invocation, onDelta);
    verify(real).embed(material, request);
    verify(real).isNonBillableLocalModel("local-model");
  }

  @Test
  void theRegistrationRulesComeFromTheRealAdapter() {
    AiProviderAdapter real = mock(AiProviderAdapter.class);
    var descriptor = new ProviderDescriptor("openai-compatible", "OpenAI compatible", "1", List.of(),
        mock(ProviderCapabilities.class));
    when(real.descriptor()).thenReturn(descriptor);
    var openAi = Map.of("baseUrl", "https://api.openai.com/v1");
    when(real.isRegistrable(openAi, "omni-moderation-latest")).thenReturn(true);
    when(real.registersEmbeddings(openAi)).thenReturn(false);
    var guarded = new ProviderRegistry(List.of(real), ProviderEndpointGuard.strict()).required("openai-compatible");

    assertThat(guarded.isRegistrable(openAi, "omni-moderation-latest")).isTrue();
    assertThat(guarded.isRegistrable(openAi, "gpt-4o-mini")).isFalse();
    assertThat(guarded.registersEmbeddings(openAi)).isFalse();
    verify(real).registersEmbeddings(openAi);
  }

  @Test
  void theGuardKeepsTheEmbeddingOnlyDeclarationOfTheProvider() {
    AiProviderAdapter real = mock(AiProviderAdapter.class);
    var descriptor = new ProviderDescriptor("onnx-local", "ONNX local", "1", List.of(),
        mock(ProviderCapabilities.class));
    when(real.descriptor()).thenReturn(descriptor);
    when(real.embeddingOnly()).thenReturn(true);

    var guarded = new ProviderRegistry(List.of(real), ProviderEndpointGuard.strict()).required("onnx-local");

    assertThat(guarded.embeddingOnly()).isTrue();
  }
}
