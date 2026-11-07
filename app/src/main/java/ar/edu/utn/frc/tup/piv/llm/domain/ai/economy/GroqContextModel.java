package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

/**
 * Modelos de la API oficial de Groq con ventana de contexto
 * certificada para reserva.
 */
public enum GroqContextModel {
  /** GPT-OSS de 120B parámetros. */
  GPT_OSS_120B("openai/gpt-oss-120b", 131072),
  /** GPT-OSS de 20B parámetros. */
  GPT_OSS_20B("openai/gpt-oss-20b", 131072);

  /** Única base URL comprendida por esta certificación. */
  private static final String CANONICAL_BASE_URL = "https://api.groq.com/openai/v1";
  /** Identificador exacto que recibe el proveedor. */
  private final String modelId;
  /** Máximo publicado de entrada y salida combinadas. */
  private final int contextTokens;

  /** @param modelIdParam identificador exacto de Groq
   * @param contextTokensParam ventana total publicada */
  GroqContextModel(String modelIdParam, int contextTokensParam) {
    modelId = modelIdParam;
    contextTokens = contextTokensParam;
  }

  /** @param baseUrl URL pública efectiva de la credencial
   * @param modelId modelo enviado en el request
   * @param maxInputTokens cota configurada para la reserva
   * @return si los tres valores coinciden con una ventana acreditada */
  public static boolean certifies(String baseUrl, String modelId, int maxInputTokens) {
    if (!CANONICAL_BASE_URL.equals(baseUrl)) {
      return false;
    }
    for (var model : values()) {
      if (model.modelId.equals(modelId) && model.contextTokens == maxInputTokens) {
        return true;
      }
    }
    return false;
  }
}
