package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Traduce el id de proveedor de moderación a la clave del AI Gateway
 * para breaker, costo y uso. Una caída de moderación no abre el breaker
 * del tutor, ni al revés. Severidad, grabaciones y eventos siguen usando
 * {@code llama-guard}, {@code omni-moderation} y {@code jev}. */
public final class ModerationGatewayProviders {

  /** Clave del safeguard de Groq en el gateway. */
  public static final String GROQ_KEY = "groq-moderation";
  /** Clave de omni-moderation de OpenAI en el gateway. */
  public static final String OPENAI_KEY = "openai-moderation";
  /** Clave de Jev en el gateway. */
  public static final String JEV_KEY = "jev-moderation";
  /** Clave del servicio de toxicidad propio en el gateway. */
  public static final String ONNX_KEY = "onnx-toxicity-moderation";
  /** Sufijo de la clave de los lotes. */
  private static final String BATCH_SUFFIX = "-batch";
  /** Sufijo de la clave de la cola de re-moderación. */
  private static final String QUEUE_SUFFIX = "-queue";
  /** Sufijo de la clave de un proveedor de moderación sin mapeo. */
  private static final String FALLBACK_SUFFIX = "-moderation";
  /** Id de proveedor de moderación → clave del gateway. */
  private static final Map<String, String> KEYS =
      Map.of(
          "llama-guard", GROQ_KEY,
          "omni-moderation", OPENAI_KEY,
          "jev", JEV_KEY,
          "onnx-toxicity", ONNX_KEY);

  private ModerationGatewayProviders() { }

  /** @return los ids de proveedor de moderación con clave propia */
  public static List<String> knownProviders() {
    return KEYS.keySet().stream().sorted().toList();
  }

  /** @param providerId id del proveedor de moderación
   * @param function función del gateway con la que se lo llama
   * @return la clave de breaker y de costo; la cola y los lotes usan una propia,
   *     así que un proveedor lento en la cola o en la calibración no abre el
   *     breaker del chat, ni al revés */
  public static String keyOf(String providerId, ModelFunction function) {
    String key = keyOf(providerId);
    return switch (function) {
      case SOCIAL_MODERATION_BATCH -> key + BATCH_SUFFIX;
      case SOCIAL_MODERATION_QUEUE -> key + QUEUE_SUFFIX;
      default -> key;
    };
  }

  /** @param providerId id del proveedor de moderación
   * @return su clave en el gateway para el chat; un id sin mapeo recibe una
   *     clave propia derivada del id (nunca la de otro), y uno vacío la genérica */
  public static String keyOf(String providerId) {
    if (providerId == null || providerId.isBlank()) {
      return "unknown" + FALLBACK_SUFFIX;
    }
    String normalized = providerId.strip().toLowerCase(Locale.ROOT);
    return KEYS.getOrDefault(normalized, normalized + FALLBACK_SUFFIX);
  }
}
