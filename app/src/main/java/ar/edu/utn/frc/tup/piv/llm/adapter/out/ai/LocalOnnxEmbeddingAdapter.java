package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderKeys;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** {@link EmbeddingPort} de ayuda: vectoriza con el ONNX local (ADR-023).
 * No resuelve despliegue ni credencial; no es {@code @Primary}, se inyecta
 * por calificador. Con provider fake (solo dev/test) usa el adaptador fake. */
@Component(LocalOnnxEmbeddingAdapter.BEAN_NAME)
public class LocalOnnxEmbeddingAdapter implements EmbeddingPort {
  /** Nombre del bean, para calificar la inyección. */
  public static final String BEAN_NAME = "localOnnxEmbeddingPort";

  /** Código de {@link ProviderException} cuando el proveedor no está instalado. */
  private static final String NOT_INSTALLED = "PROVIDER_NOT_INSTALLED";

  /** Material sin configuración ni secretos: el adaptador local no los usa. */
  private static final ProviderCredentialMaterial NO_CREDENTIAL =
      new ProviderCredentialMaterial(ProviderKeys.ONNX_LOCAL, Map.of(), Map.of());

  /** Clave del proveedor fake, que solo existe en dev/test. */
  private static final String FAKE_PROVIDER = "fake";

  /** Proveedores instalados. */
  private final ProviderRegistry registry;

  /** Vectores determinísticos para provider fake; vacío fuera de dev/test. */
  private final Optional<FakeEmbeddingAdapter> fakeAdapter;

  /** @param registryParam proveedores instalados
   * @param fakeParam adaptador fake, si el perfil activo lo registra */
  public LocalOnnxEmbeddingAdapter(
      ProviderRegistry registryParam, Optional<FakeEmbeddingAdapter> fakeParam) {
    this.registry = registryParam;
    this.fakeAdapter = fakeParam;
  }

  /** @param text texto a vectorizar
   * @return nunca devuelve: falta el modelo a usar
   * @throws IllegalStateException siempre: hace falta el modelo a usar */
  @Override
  public EmbeddingResult embed(String text) {
    throw withoutModel();
  }

  /** @param texts textos a vectorizar
   * @return nunca devuelve: falta el modelo a usar
   * @throws IllegalStateException siempre: hace falta el modelo a usar */
  @Override
  public List<EmbeddingResult> embedBatch(List<String> texts) {
    throw withoutModel();
  }

  /** @param deployment modelo fijo de ayuda (no se busca en la base)
   * @param text pregunta a vectorizar
   * @return el vector de la pregunta */
  @Override
  public EmbeddingResult embedQuery(ModelDeploymentSummary deployment, String text) {
    if (isFakeOrValidateLocal(deployment)) {
      return asDeployment(fake().embed(text), deployment);
    }
    return embedAll(deployment, List.of(text), EmbeddingInputType.QUERY).get(0);
  }

  /** @param deployment modelo fijo de ayuda (no se busca en la base)
   * @param texts chunks a vectorizar
   * @return un vector por chunk, en el mismo orden */
  @Override
  public List<EmbeddingResult> embedDocuments(
      ModelDeploymentSummary deployment, List<String> texts) {
    if (isFakeOrValidateLocal(deployment)) {
      return fake().embedBatch(texts).stream()
          .map(result -> asDeployment(result, deployment)).toList();
    }
    return embedAll(deployment, texts, EmbeddingInputType.DOCUMENT);
  }

  /** @return la clave del proveedor local */
  @Override
  public String provider() {
    return ProviderKeys.ONNX_LOCAL;
  }

  /** @return "deployment-selected": el modelo llega con cada llamada */
  @Override
  public String model() {
    return "deployment-selected";
  }

  private List<EmbeddingResult> embedAll(
      ModelDeploymentSummary deployment, List<String> texts, EmbeddingInputType inputType) {
    ProviderEmbeddings reply;
    try {
      reply = registry.required(ProviderKeys.ONNX_LOCAL)
          .embed(NO_CREDENTIAL, new ProviderEmbeddingRequest(deployment.modelId(), texts, inputType));
    } catch (ProviderException failure) {
      if (NOT_INSTALLED.equals(failure.code())) {
        throw new ModelUnavailableException(
            "ONNX local no está habilitado (LLM_ONNX_LOCAL_ENABLED)", failure);
      }
      throw failure;
    }
    if (reply.vectors().size() != texts.size()) {
      throw new InvalidEmbeddingException(
          "El proveedor devolvió " + reply.vectors().size() + " vectores para " + texts.size() + " textos");
    }
    // Los tokens del lote van en el primer resultado para que el registro de
    // uso los cuente una sola vez (#3951).
    List<EmbeddingResult> results = new ArrayList<>(reply.vectors().size());
    for (int i = 0; i < reply.vectors().size(); i++) {
      results.add(new EmbeddingResult(
          reply.vectors().get(i), ProviderKeys.ONNX_LOCAL, deployment.modelId(),
          i == 0 ? reply.inputTokens() : 0));
    }
    return results;
  }

  private static boolean isFakeOrValidateLocal(ModelDeploymentSummary deployment) {
    String provider = deployment.provider().strip().toLowerCase(Locale.ROOT);
    if (FAKE_PROVIDER.equals(provider)) {
      return true;
    }
    if (!ProviderKeys.ONNX_LOCAL.equals(provider)) {
      throw new ModelUnavailableException(
          "llm.help.embedding.provider: solo se admite onnx-local para embeddings de ayuda");
    }
    return false;
  }

  // El vector fake se etiqueta con el modelo asignado, como uno real (#3949).
  private static EmbeddingResult asDeployment(
      EmbeddingResult result, ModelDeploymentSummary deployment) {
    return new EmbeddingResult(result.vector(), deployment.provider(), deployment.modelId());
  }

  private FakeEmbeddingAdapter fake() {
    return fakeAdapter.orElseThrow(() -> new ModelUnavailableException(
        "El provider fake solo existe con los perfiles dev/test"));
  }

  private static IllegalStateException withoutModel() {
    return new IllegalStateException("LocalOnnxEmbeddingAdapter necesita el modelo de ayuda resuelto");
  }
}
