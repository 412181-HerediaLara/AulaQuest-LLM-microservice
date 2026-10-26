package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;

/** Filtra el catálogo de Google a modelos que este adapter puede usar para
 * evaluación conversacional de texto. */
final class GeminiModelCatalog {
  /** Familias que pueden exponer {@code generateContent}, pero requieren un
   * contrato de imagen, audio, voz, investigación o agente distinto al chat. */
  private static final List<String> NON_TEXT_MARKERS = List.of(
      "image", "nano-banana", "tts", "transcribe", "lyria", "robotics",
      "computer-use", "antigravity", "deep-research", "omni");

  /** Modelos que ofrece el descubrimiento por defecto: los de chat que el
   * relevamiento de proveedores por dominio no marca como «No compatible».
   * Gemini 2.5 Flash-Lite ya fue retirado y el resto del catálogo no está
   * evaluado. La configuración puede ampliar esta lista. */
  private static final Set<String> DEFAULT_OFFERED_MODELS = Set.of("gemini-3.5-flash-lite");

  /** Clave de metadata con la ventana de contexto publicada por Google. */
  private static final String CONTEXT_WINDOW_TOKENS = "context_window_tokens";
  /** Campo del catálogo con el tope de tokens de entrada. */
  private static final String INPUT_TOKEN_LIMIT = "inputTokenLimit";
  /** Clave de metadata con el método de generación soportado. */
  private static final String GENERATION_METHOD = "generation_method";
  /** Método que Google anuncia para los modelos invocables por chat. */
  private static final String GENERATE_CONTENT = "generateContent";

  private GeminiModelCatalog() { }

  /** @param modelId identificador informado por Gemini
   * @return si el backend puede invocarlo con un prompt y consumir texto */
  static boolean isTextModel(String modelId) {
    String id = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
    return !id.isBlank() && NON_TEXT_MARKERS.stream().noneMatch(id::contains);
  }

  /** @param modelId id del modelo, con o sin el prefijo {@code models/}
   * @return {@code true} si el modelo está en la lista por defecto */
  static boolean isOffered(String modelId) {
    return isOffered(modelId, DEFAULT_OFFERED_MODELS);
  }

  /** @param modelId id del modelo, con o sin el prefijo {@code models/}
   * @param allowedModels ids habilitados por configuración
   * @return {@code true} si el modelo está en la lista indicada */
  static boolean isOffered(String modelId, Set<String> allowedModels) {
    String id = modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
    return allowedModels.contains(id.replaceFirst("^models/", ""));
  }

  /** Normaliza la lista configurada; vacía conserva la lista por defecto.
   * @param configured ids separados por coma, con o sin {@code models/}
   * @return ids comparables */
  static Set<String> normalizeAllowed(java.util.Collection<String> configured) {
    if (configured == null) {
      return DEFAULT_OFFERED_MODELS;
    }
    var normalized = configured.stream()
        .filter(id -> id != null && !id.isBlank())
        .map(id -> id.trim().toLowerCase(Locale.ROOT).replaceFirst("^models/", ""))
        .collect(java.util.stream.Collectors.toUnmodifiableSet());
    return normalized.isEmpty() ? DEFAULT_OFFERED_MODELS : normalized;
  }

  /** Google lista recursos de imagen, audio y agentes junto a los modelos de
   * chat. Solo se ofrecen candidatos de texto que el proveedor declara
   * invocables con {@code generateContent}.
   * @param model recurso del catálogo devuelto por el proveedor
   * @return {@code true} si el modelo admite {@code generateContent} */
  static boolean supportsGenerateContent(JsonNode model) {
    return StreamSupport.stream(model.path("supportedGenerationMethods").spliterator(), false)
        .map(JsonNode::asText)
        .anyMatch(GENERATE_CONTENT::equals);
  }

  /** Conserva la etiqueta y revisión del catálogo, más la ventana de contexto
   * cuando Google la publica.
   * @param model recurso del catálogo devuelto por el proveedor
   * @param capabilities capacidades declaradas por el adapter
   * @return descriptor normalizado del modelo con sus capacidades */
  static ModelDescriptor toDescriptor(JsonNode model, ProviderCapabilities capabilities) {
    String id = model.path("name").asText().replaceFirst("^models/", "").trim();
    String displayName = model.path("displayName").asText().trim();
    String revision = model.path("version").asText().trim();
    return new ModelDescriptor(
        id,
        displayName.isBlank() ? id : displayName,
        revision.isBlank() ? null : revision,
        capabilities,
        metadataOf(model));
  }

  /** Conserva el método de generación y, si Google lo publica, el tope de
   * tokens de entrada como ventana de contexto certificable.
   * @param model recurso del catálogo devuelto por el proveedor
   * @return metadatos del modelo sin valores por defecto */
  private static Map<String, Object> metadataOf(JsonNode model) {
    JsonNode inputLimit = model.path(INPUT_TOKEN_LIMIT);
    if (!inputLimit.isNumber() || inputLimit.longValue() <= 0) {
      return Map.of(GENERATION_METHOD, GENERATE_CONTENT);
    }
    return Map.of(
        GENERATION_METHOD, GENERATE_CONTENT,
        CONTEXT_WINDOW_TOKENS, inputLimit.longValue());
  }
}
