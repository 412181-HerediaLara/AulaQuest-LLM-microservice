package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

  /** Host de la API oficial de OpenAI: su key es solo para la moderación social
   * del chat (omni-moderation), así que no ofrece modelos de chat ni de embeddings. */
  private static final String OPENAI_HOST = "api.openai.com";

  /** Modelos que ofrece el descubrimiento en Groq: los que la plataforma usa hoy
   * (tutor, clasificador de intención y candidato a evaluador). */
  private static final Set<String> GROQ_MODELS =
      Set.of("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b");

  /** Modelos que ofrece el descubrimiento en OpenRouter. Solo la variante paga:
   * los ids {@code :free} quedan afuera. */
  private static final Set<String> OPENROUTER_MODELS =
      Set.of("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b");

  /** Clasificadores de la moderación social del chat que ofrece el
   * descubrimiento de cada host: el safeguard de Groq y omni-moderation de
   * OpenAI. No son modelos de chat ({@link #isChatModel} los descarta por
   * «guard» y «moderation»), así que van aparte. */
  private static final Map<String, Set<String>> MODERATION_BY_HOST =
      Map.of(
          "api.groq.com", Set.of("openai/gpt-oss-safeguard-20b"),
          OPENAI_HOST, Set.of("omni-moderation-latest"));

  /** Modelos de decisión tipada que ofrece el descubrimiento de cada host. */
  private static final Map<String, Set<String>> DECISION_BY_HOST =
      Map.of("openrouter.ai", Set.of("typesafe/jev-1.13"));

  /** Hosts cuyas credenciales restringen el descubrimiento a una lista fija; el
   * resto de los endpoints compatibles (institucionales o locales) conserva el
   * descubrimiento genérico. La lista de OpenAI oficial está vacía a propósito. */
  private static final Map<String, Set<String>> MODELS_BY_HOST =
      Map.of("api.groq.com", GROQ_MODELS, "openrouter.ai", OPENROUTER_MODELS, OPENAI_HOST, Set.of());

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

  /** @param baseUrl URL base de la credencial
   * @param modelId id tal como lo lista {@code /models}
   * @return {@code true} si el modelo se ofrece para esa credencial: en un host
   *     con lista fija, solo los de la lista; en cualquier otro, todos */
  public static boolean isOffered(String baseUrl, String modelId) {
    Set<String> fixed = MODELS_BY_HOST.get(host(baseUrl));
    return fixed == null || fixed.contains(normalized(modelId));
  }

  /** @param baseUrl URL base de la credencial
   * @param modelId id tal como lo lista {@code /models}
   * @return {@code true} si es un clasificador de moderación que se ofrece en
   *     ese host */
  public static boolean isOfferedModeration(String baseUrl, String modelId) {
    return MODERATION_BY_HOST.getOrDefault(host(baseUrl), Set.of()).contains(normalized(modelId));
  }

  /** @param baseUrl URL base de la credencial
   * @param modelId id tal como lo lista {@code /models}
   * @return {@code true} si es un modelo de decisiones que se ofrece en ese
   *     host */
  public static boolean isOfferedDecision(String baseUrl, String modelId) {
    return DECISION_BY_HOST.getOrDefault(host(baseUrl), Set.of()).contains(normalized(modelId));
  }

  /** @param baseUrl URL base de la credencial
   * @return lista ordenada de modelos de decisión ofrecidos para ese host */
  public static List<String> decisionModels(String baseUrl) {
    return DECISION_BY_HOST.getOrDefault(host(baseUrl), Set.of())
        .stream()
        .sorted()
        .toList();
  }

  /** @param baseUrl URL base de la credencial
   * @param modelId modelo de chat, moderación o decisión a registrar
   * @return {@code true} si se ofrece como chat, como moderación o como
   *     decisión; un clasificador o modelo de decisión, solo en el host que
   *     lo ofrece aunque el resto no tenga lista fija */
  public static boolean isRegistrable(String baseUrl, String modelId) {
    return isOfferedModeration(baseUrl, modelId)
        || isOfferedDecision(baseUrl, modelId)
        || (isChatModel(modelId) && isOffered(baseUrl, modelId));
  }

  /** @param baseUrl URL base de la credencial
   * @return {@code true} si el host restringe el chat a una lista fija con
   *     modelos; la lista vacía de un host solo de moderación no cuenta */
  public static boolean hasFixedChatList(String baseUrl) {
    Set<String> fixed = MODELS_BY_HOST.get(host(baseUrl));
    return fixed != null && !fixed.isEmpty();
  }

  /** @param baseUrl URL base de la credencial
   * @return {@code true} si el host solo ofrece clasificadores de moderación: su
   *     lista fija de chat está vacía y tampoco registra embeddings */
  public static boolean isModerationOnly(String baseUrl) {
    Set<String> fixed = MODELS_BY_HOST.get(host(baseUrl));
    return fixed != null && fixed.isEmpty();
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
        base.providerFingerprint(),
        base.tools());
  }

  /** @param baseUrl URL base de la credencial
   * @return su host en minúsculas, o vacío si no se puede leer */
  static String host(String baseUrl) {
    if (baseUrl == null) {
      return "";
    }
    try {
      String host = URI.create(baseUrl.trim()).getHost();
      return host == null ? "" : host.toLowerCase(Locale.ROOT);
    } catch (IllegalArgumentException exception) {
      return "";
    }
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
