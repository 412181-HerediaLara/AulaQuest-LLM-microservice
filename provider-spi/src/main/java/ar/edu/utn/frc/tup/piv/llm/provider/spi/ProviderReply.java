package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.List;

/** @param text contenido devuelto, con conteos parciales o ausentes explícitos
 * @param inputTokens vista legacy, cero cuando falta
 * @param outputTokens vista legacy, cero cuando falta
 * @param providerFingerprint huella del proveedor
 * @param reportedUsage conteos originales, incluidos los nulos
 * @param finishReason por qué terminó la generación, normalizado
 * @param toolCalls tools the model asked to run; empty when it asked for none */
@SuppressWarnings("PMD.CommentSize")
public record ProviderReply(String text, int inputTokens, int outputTokens,
    String providerFingerprint, ReportedUsage reportedUsage, FinishReason finishReason,
    List<ToolCall> toolCalls) {
  /** Uso original del SDK sin convertir ausencia en cero.
   * @param inputTokens entrada informada
   * @param outputTokens salida facturable, razonamiento incluido
   * @param reasoningTokens parte de la salida que fue razonamiento
   * @param cacheReadTokens part of the input served from the provider's prompt cache, or {@code null}
   * @param cacheWriteTokens part of the input written to the prompt cache, or {@code null} */
  public record ReportedUsage(Integer inputTokens, Integer outputTokens, Integer reasoningTokens,
      Integer cacheReadTokens, Integer cacheWriteTokens) {
    /** Rechaza conteos negativos en la frontera SDK. */
    public ReportedUsage {
      if (negative(inputTokens) || negative(outputTokens) || negative(reasoningTokens)
          || negative(cacheReadTokens) || negative(cacheWriteTokens)) {
        throw new IllegalArgumentException("Usage reportado inválido");
      }
    }

    /** Constructor for providers that report reasoning but no cache counts.
     * @param inputParam entrada informada
     * @param outputParam salida informada
     * @param reasoningParam razonamiento informado */
    public ReportedUsage(Integer inputParam, Integer outputParam, Integer reasoningParam) {
      this(inputParam, outputParam, reasoningParam, null, null);
    }

    /** Constructor compatible para proveedores que no informan razonamiento.
     * @param inputParam entrada informada
     * @param outputParam salida informada */
    public ReportedUsage(Integer inputParam, Integer outputParam) {
      this(inputParam, outputParam, null);
    }

    private static boolean negative(Integer value) {
      return value != null && value < 0;
    }
  }

  /** Motivo de fin de la generación, común a todos los proveedores. */
  public enum FinishReason {
    /** Terminó sola. */
    STOP,
    /** Se cortó por el tope de tokens de salida. */
    LENGTH,
    /** La cortó un filtro de contenido del proveedor. */
    BLOCKED,
    /** The model stopped to ask the caller to run one or more tools. */
    TOOL_USE,
    /** El proveedor no lo informó o no tiene equivalente. */
    UNKNOWN
  }

  /** Mantiene coherentes la vista legacy y los conteos originales. */
  @SuppressWarnings("PMD.UnusedAssignment")
  public ProviderReply {
    if (reportedUsage == null) {
      reportedUsage = new ReportedUsage(null, null);
    }
    if (finishReason == null) {
      finishReason = FinishReason.UNKNOWN;
    }
    toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    int expectedInput = reportedUsage.inputTokens() == null ? 0 : reportedUsage.inputTokens();
    int expectedOutput = reportedUsage.outputTokens() == null ? 0 : reportedUsage.outputTokens();
    if (inputTokens != expectedInput || outputTokens != expectedOutput) {
      throw new IllegalArgumentException("Vistas de usage inconsistentes");
    }
  }

  /** Constructor for replies that carry no tool calls.
   * @param textParam respuesta
   * @param inputParam entrada
   * @param outputParam salida
   * @param fingerprintParam huella
   * @param usageParam conteos originales
   * @param finishParam motivo de fin */
  public ProviderReply(String textParam, int inputParam, int outputParam, String fingerprintParam,
      ReportedUsage usageParam, FinishReason finishParam) {
    this(textParam, inputParam, outputParam, fingerprintParam, usageParam, finishParam, List.of());
  }

  /** Constructor compatible para adapters que no informan el motivo de fin.
   * @param textParam respuesta
   * @param inputParam entrada
   * @param outputParam salida
   * @param fingerprintParam huella
   * @param usageParam conteos originales */
  public ProviderReply(String textParam, int inputParam, int outputParam, String fingerprintParam,
      ReportedUsage usageParam) {
    this(textParam, inputParam, outputParam, fingerprintParam, usageParam, FinishReason.UNKNOWN);
  }

  /** Constructor compatible para adapters que informan ambos conteos.
   * @param textParam respuesta
   * @param inputParam entrada
   * @param outputParam salida
   * @param fingerprintParam huella */
  public ProviderReply(String textParam, int inputParam, int outputParam, String fingerprintParam) {
    this(textParam, inputParam, outputParam, fingerprintParam, new ReportedUsage(inputParam, outputParam));
  }

  /** @return descripción sin contenido sensible */
  @Override
  public String toString() {
    return "ProviderReply[content redacted]";
  }

  /** @return si ambos conteos fueron reportados, incluso cuando valen cero */
  public boolean usageReported() {
    return reportedUsage != null && reportedUsage.inputTokens() != null && reportedUsage.outputTokens() != null;
  }
}
