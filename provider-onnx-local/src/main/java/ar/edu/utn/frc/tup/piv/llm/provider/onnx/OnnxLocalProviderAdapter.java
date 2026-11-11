package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.EmbeddingInputType;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderKeys;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.util.List;
import java.util.Map;

/** Proveedor de embeddings en proceso (ADR-023): el material del docente nunca
 * sale del servicio. Solo vectoriza; no genera texto, así que no sirve para
 * tutor, evaluador ni moderador. Sin credenciales: la "credencial" solo existe
 * para que el deployment pase por el mismo flujo de M1 que el resto. */
final class OnnxLocalProviderAdapter implements AiProviderAdapter {
  /** Clave bajo la que se registra este proveedor. */
  static final String PROVIDER_KEY = ProviderKeys.ONNX_LOCAL;

  /** Descubrimiento de modelos sí (el empaquetado); nada de generación de texto. */
  private static final ProviderCapabilities CAPABILITIES =
      new ProviderCapabilities(true, false, false, false, false, false, false, false, false);

  /** Modelo y prefijos configurados. */
  private final OnnxLocalSettings settings;

  /** Motor de inferencia ya cargado. */
  private final TextEmbedder embedder;

  /** @param settingsParam modelo y prefijos configurados
   * @param embedderParam motor de inferencia ya cargado */
  OnnxLocalProviderAdapter(OnnxLocalSettings settingsParam, TextEmbedder embedderParam) {
    this.settings = settingsParam;
    this.embedder = embedderParam;
  }

  @Override
  public ProviderDescriptor descriptor() {
    return new ProviderDescriptor(
        PROVIDER_KEY, "ONNX local (embeddings en proceso)", "1", List.of(), CAPABILITIES);
  }

  @Override
  public void validate(ProviderCredentialMaterial credential) {
    if (!PROVIDER_KEY.equals(credential.providerKey())) {
      throw new ProviderException(
          "INVALID_CREDENTIAL", "La credencial debe usar provider_key=" + PROVIDER_KEY);
    }
  }

  @Override
  public boolean embeddingOnly() {
    return true;
  }

  @Override
  public boolean isNonBillableLocalModel(String modelId) {
    return embedder instanceof OnnxTextEmbedder && settings.modelId().equals(modelId);
  }

  @Override
  public List<ModelDescriptor> discoverModels(ProviderCredentialMaterial credential) {
    validate(credential);
    return List.of(
        new ModelDescriptor(
            settings.modelId(), settings.modelId(), "1", CAPABILITIES, Map.of("runtime", "onnx")));
  }

  /** @throws ProviderException siempre: este proveedor no genera texto */
  @Override
  public ProviderReply invoke(ProviderCredentialMaterial credential, ProviderInvocation invocation) {
    throw new ProviderException(
        "UNSUPPORTED_OPERATION", "El proveedor " + PROVIDER_KEY + " solo genera embeddings");
  }

  @Override
  public ProviderEmbeddings embed(
      ProviderCredentialMaterial credential, ProviderEmbeddingRequest request) {
    validate(credential);
    if (!settings.modelId().equals(request.modelId())) {
      throw new ProviderException(
          "MODEL_NOT_AVAILABLE",
          "El modelo " + request.modelId() + " no está cargado; el disponible es "
              + settings.modelId());
    }
    if (request.texts().isEmpty()) {
      return new ProviderEmbeddings(List.of(), 0);
    }
    String prefix =
        request.inputType() == EmbeddingInputType.QUERY
            ? settings.queryPrefix()
            : settings.documentPrefix();
    List<String> prepared = request.texts().stream().map(text -> prefixed(prefix, text)).toList();
    TextEmbedder.Result result;
    try {
      result = embedder.embedAll(prepared);
    } catch (RuntimeException exception) {
      // Un fallo del motor en proceso es saturación recuperable, no un material
      // inválido: sin la categoría, ProviderException cae en UNKNOWN y la
      // ingesta lo manda a DLQ en el primer intento (EP-09).
      throw new ProviderException(
          "PROVIDER_INVOCATION_FAILED",
          "El modelo ONNX local no pudo vectorizar",
          exception,
          ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
    }
    return new ProviderEmbeddings(result.vectors(), result.inputTokens());
  }

  private static String prefixed(String prefix, String text) {
    return prefix == null || prefix.isBlank() ? text : prefix.strip() + " " + text;
  }
}
