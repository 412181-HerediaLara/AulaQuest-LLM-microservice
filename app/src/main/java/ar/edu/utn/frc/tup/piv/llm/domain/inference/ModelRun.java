package ar.edu.utn.frc.tup.piv.llm.domain.inference;

/** Datos técnicos de la llamada al modelo, sin contenido.
 * @param model modelo que respondió, o {@code null} si no se conoce
 * @param usage tokens, o {@code null} si el proveedor no los informó
 * @param finish por qué terminó la generación, o {@code null} si se ignora */
public record ModelRun(Model model, Usage usage, FinishReason finish) {

  /** @param provider proveedor
   * @param modelId modelo
   * @param configurationVersion versión de la configuración vigente */
  public record Model(String provider, String modelId, String configurationVersion) { }

  /** @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @param providerReported si los informó el proveedor (si no, se estimaron) */
  public record Usage(int inputTokens, int outputTokens, boolean providerReported) { }

  /** Por qué terminó la generación. */
  public enum FinishReason {
    /** Terminó sola. */
    STOP,
    /** Se cortó por el límite de salida. */
    LENGTH,
    /** Lo cortó un filtro de contenido. */
    CONTENT_FILTER,
    /** Terminó con error. */
    ERROR
  }
}
