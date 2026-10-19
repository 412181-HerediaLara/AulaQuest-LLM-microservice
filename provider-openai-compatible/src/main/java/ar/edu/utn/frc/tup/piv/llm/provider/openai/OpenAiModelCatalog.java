package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Decide qué modelos del catálogo {@code /models} sirven para evaluar y con qué
 * parámetros de inferencia. {@code /models} lista también embeddings, audio,
 * imágenes y moderación, y los modelos de razonamiento rechazan
 * {@code temperature}, {@code top_p} y {@code seed}. */
public final class OpenAiModelCatalog {
  /** Fragmentos de id de modelos que no generan texto de chat. */
  private static final List<String> NON_CHAT_MARKERS =
      List.of(
          "embedding", "embed-", "whisper", "tts", "transcribe", "dall-e", "gpt-image",
          "moderation", "realtime", "audio", "speech", "guard", "rerank", "davinci", "babbage",
          "sora", "image", "vision-preview", "search-preview", "codex");

  /** Host de Groq: solo sus credenciales restringen el descubrimiento
   * a {@link #ALLOWED}. */
  private static final String GROQ_HOST = "api.groq.com";

  /** Modelos que ofrece el descubrimiento en Groq: los que la plataforma usa hoy
   * (tutor, clasificador de intención y candidato a evaluador). */
  private static final Set<String> ALLOWED =
      Set.of("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b");

  /** Familias de razonamiento: o1, o3, o4-mini, gpt-5, gpt-5-mini, gpt-5.1, etc. */
  private static final Pattern REASONING =
      Pattern.compile("^(o\\d+(-.*)?|gpt-5([.-].*)?)$");

  private OpenAiModelCatalog() { }

  /** @param modelId id tal como lo lista {@code /models}
   * @return {@code true} si el modelo genera texto de chat */
  public static boolean isChatModel(String modelId) {
    String id = normalized(modelId);
    return !id.isBlank() && NON_CHAT_MARKERS.stream().noneMatch(id::contains);
  }

  /** @param modelId id tal como lo lista {@code /models}
   * @return {@code true} si el modelo está entre los que la plataforma ofrece */
  public static boolean isAllowed(String modelId) {
    return ALLOWED.contains(normalized(modelId));
  }

  /** El resto de los endpoints compatibles (OpenAI, OpenRouter, institucionales o
   * locales) publica otros ids y conserva el descubrimiento genérico.
   * @param baseUrl URL base de la credencial
   * @return {@code true} si la credencial apunta a Groq */
  public static boolean isGroq(String baseUrl) {
    if (baseUrl == null) {
      return false;
    }
    try {
      String host = URI.create(baseUrl.trim()).getHost();
      return host != null && GROQ_HOST.equalsIgnoreCase(host);
    } catch (IllegalArgumentException exception) {
      return false;
    }
  }

  /** @param modelId id del modelo
   * @return {@code true} si es un modelo de razonamiento, que fija sus parámetros */
  public static boolean isReasoningModel(String modelId) {
    String id = lastSegment(normalized(modelId));
    return !"gpt-5-chat-latest".equals(id) && REASONING.matcher(id).matches();
  }

  /** @param modelId id del modelo
   * @param base capacidades genéricas del proveedor
   * @return capacidades reales del modelo: los de razonamiento no admiten
   *     temperatura, top_p ni semilla */
  public static ProviderCapabilities capabilitiesFor(String modelId, ProviderCapabilities base) {
    if (!isReasoningModel(modelId)) {
      return base;
    }
    return new ProviderCapabilities(
        base.modelDiscovery(),
        base.streaming(),
        base.structuredJson(),
        false,
        false,
        false,
        base.topK(),
        base.providerFingerprint());
  }

  private static String normalized(String modelId) {
    return modelId == null ? "" : modelId.trim().toLowerCase(Locale.ROOT);
  }

  /** OpenRouter y similares anteponen el vendor: {@code openai/gpt-5-mini}.
   * @param id id del modelo, posiblemente con prefijo de vendor
   * @return el id sin el prefijo de vendor */
  private static String lastSegment(String id) {
    return id.substring(id.lastIndexOf('/') + 1);
  }
}
