package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Alias exclusivo del laboratorio local que mantiene una clave de proveedor
 * independiente y delega el protocolo OpenAI-compatible al adapter compartido. */
final class LocalDemoOpenAiCompatibleAliasProviderAdapter implements AiProviderAdapter {
  /** Adapter OpenAI-compatible reutilizado para todas las operaciones. */
  private final AiProviderAdapter delegate;
  /** Descriptor que preserva la clave independiente del alias. */
  private final ProviderDescriptor aliasDescriptor;

  /** @param providerKey clave aislada para el gateway local.
   * @param delegateParam adapter OpenAI-compatible que ejecuta las llamadas */
  LocalDemoOpenAiCompatibleAliasProviderAdapter(String providerKey, AiProviderAdapter delegateParam) {
    this.delegate = delegateParam;
    ProviderDescriptor source = delegateParam.descriptor();
    this.aliasDescriptor = new ProviderDescriptor(
        providerKey,
        "Demo " + providerKey,
        source.adapterVersion(),
        source.credentialFields(),
        source.capabilities());
  }

  @Override
  public ProviderDescriptor descriptor() {
    return aliasDescriptor;
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    delegate.validate(credential);
  }

  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    return delegate.discoverModels(credential);
  }

  @Override
  public ProviderReply invoke(
      ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    return delegate.invoke(credential, invocation);
  }

  @Override
  public ProviderReply invoke(
      ProviderCredentialMaterial credential, ProviderInvocation invocation, ResponseFormat format) {
    return delegate.invoke(credential, invocation, format);
  }

  @Override
  public ProviderReply stream(
      ProviderCredentialMaterial credential,
      ProviderInvocation invocation,
      Consumer<String> onDelta) {
    return delegate.stream(credential, invocation, onDelta);
  }

  @Override
  public ProviderReply stream(
      ProviderCredentialMaterial credential,
      ProviderInvocation invocation,
      ProviderStreamListener listener,
      StreamControl control) {
    return delegate.stream(credential, invocation, listener, control);
  }

  @Override
  public ProviderEmbeddings embed(
      ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
    return delegate.embed(credential, request);
  }

  @Override
  public boolean isRegistrable(Map<String, String> configuration, String modelId) {
    return delegate.isRegistrable(configuration, modelId);
  }

  @Override
  public boolean registersEmbeddings(Map<String, String> configuration) {
    return delegate.registersEmbeddings(configuration);
  }
}
