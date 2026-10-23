package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.util.List;

/** Motor simulado solo en este IT: no acredita una ejecución real del modelo ONNX. */
final class SyntheticLocalEmbeddingProvider implements AiProviderAdapter {
  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor("onnx-local", "synthetic local", "1", List.of(),
        new ProviderCapabilities(true, false, false, false, false, false, false, false));
  }

  @Override
  public boolean isNonBillableLocalModel(String modelId) {
    return "synthetic-local".equals(modelId);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    // No secretos ni transporte externo en el fixture.
  }

  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    return List.of();
  }

  @Override
  public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    throw new UnsupportedOperationException("El fixture solo vectoriza");
  }

  @Override
  public ProviderEmbeddings embed(ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
    return new ProviderEmbeddings(request.texts().stream().map(text -> new float[768]).toList(), 12);
  }
}
