package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Respuesta compatible con conteos parciales o ausentes explícitos.
 * @param text contenido devuelto
 * @param inputTokens vista legacy, cero cuando falta
 * @param outputTokens vista legacy, cero cuando falta
 * @param providerFingerprint huella del proveedor
 * @param reportedUsage conteos originales, incluidos los nulos */
public record ProviderReply(String text, int inputTokens, int outputTokens,
    String providerFingerprint, ReportedUsage reportedUsage) {
  /** Uso original del SDK sin convertir ausencia en cero.
   * @param inputTokens entrada informada
   * @param outputTokens salida informada */
  public record ReportedUsage(Integer inputTokens, Integer outputTokens) {
    /** Rechaza conteos negativos en la frontera SDK. */
    public ReportedUsage {
      if ((inputTokens != null && inputTokens < 0) || (outputTokens != null && outputTokens < 0)) {
        throw new IllegalArgumentException("Usage reportado inválido");
      }
    }
  }

  /** Mantiene coherentes la vista legacy y los conteos originales. */
  public ProviderReply {
    if (reportedUsage == null) {
      reportedUsage = new ReportedUsage(null, null);
    }
    int expectedInput = reportedUsage.inputTokens() == null ? 0 : reportedUsage.inputTokens();
    int expectedOutput = reportedUsage.outputTokens() == null ? 0 : reportedUsage.outputTokens();
    if (inputTokens != expectedInput || outputTokens != expectedOutput) {
      throw new IllegalArgumentException("Vistas de usage inconsistentes");
    }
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
