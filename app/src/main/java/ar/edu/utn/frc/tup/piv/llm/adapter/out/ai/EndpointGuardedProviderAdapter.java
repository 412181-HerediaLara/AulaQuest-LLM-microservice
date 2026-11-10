package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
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

/** Aplica {@link ProviderEndpointGuard} antes de cada operación del adapter.
 * Validar es el paso de "guardar"; descubrir, invocar y embeddings son
 * "conectar". Se revisa en los dos porque un host público puede pasar a
 * resolver a una dirección interna después de guardado. */
final class EndpointGuardedProviderAdapter implements AiProviderAdapter {

  /** Adapter real del proveedor. */
  private final AiProviderAdapter delegate;

  /** Control de direcciones internas. */
  private final ProviderEndpointGuard guard;

  /** @param delegateParam adapter real del proveedor
   * @param guardParam control de direcciones internas */
  EndpointGuardedProviderAdapter(AiProviderAdapter delegateParam, ProviderEndpointGuard guardParam) {
    this.delegate = delegateParam;
    this.guard = guardParam;
  }

  @Override
  public ProviderDescriptor descriptor() {
    return delegate.descriptor();
  }

  @Override
  public boolean isNonBillableLocalModel(String modelId) {
    return delegate.isNonBillableLocalModel(modelId);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    delegate.validate(credential);
    guard.check(credential);
  }

  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    guard.check(credential);
    return delegate.discoverModels(credential);
  }

  @Override
  public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    guard.check(credential);
    return delegate.invoke(credential, invocation);
  }

  // Sin esta sobrecarga regía la del SPI, que descarta el formato.
  @Override
  public ProviderReply invoke(
      ProviderCredentialMaterial credential, ProviderInvocation invocation, ResponseFormat format) {
    guard.check(credential);
    return delegate.invoke(credential, invocation, format);
  }

  @Override
  public ProviderReply stream(
      ProviderCredentialMaterial credential, ProviderInvocation invocation, Consumer<String> onDelta) {
    guard.check(credential);
    return delegate.stream(credential, invocation, onDelta);
  }

  @Override
  public ProviderReply stream(ProviderCredentialMaterial credential, ProviderInvocation invocation,
      ProviderStreamListener listener, StreamControl control) {
    guard.check(credential);
    return delegate.stream(credential, invocation, listener, control);
  }

  @Override
  public ProviderEmbeddings embed(ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
    guard.check(credential);
    return delegate.embed(credential, request);
  }

  @Override
  public ProviderCapabilities capabilitiesFor(String modelId) {
    return delegate.capabilitiesFor(modelId);
  }

  @Override
  public boolean isRegistrable(Map<String, String> configuration, String modelId) {
    return delegate.isRegistrable(configuration, modelId);
  }

  @Override
  public boolean registersEmbeddings(Map<String, String> configuration) {
    return delegate.registersEmbeddings(configuration);
  }

  @Override
  public boolean embeddingOnly() {
    return delegate.embeddingOnly();
  }
}
