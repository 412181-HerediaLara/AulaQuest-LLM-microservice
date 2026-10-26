package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import java.util.Objects;

/** Uso físico con procedencia explícita; UNKNOWN nunca significa cero.
 * @param inputTokens tokens de entrada, nulos si se desconocen
 * @param outputTokens tokens de salida, nulos si se desconocen
 * @param quality calidad del conteo */
public record TokenUsage(Integer inputTokens, Integer outputTokens, Quality quality) {
  /** Calidad de la evidencia del proveedor o del estimador local. */
  public enum Quality { REPORTED, ESTIMATED, UNKNOWN }

  /** Impide convertir ausencia en consumo gratuito conocido. */
  public TokenUsage {
    Objects.requireNonNull(quality, "quality");
    if (quality == Quality.UNKNOWN) {
      if (inputTokens != null || outputTokens != null) {
        throw new IllegalArgumentException("UNKNOWN debe conservar valores desconocidos");
      }
    } else if ((inputTokens == null && outputTokens == null)
        || (inputTokens != null && inputTokens < 0) || (outputTokens != null && outputTokens < 0)) {
      throw new IllegalArgumentException("Conteo de tokens inválido");
    }
  }


  /** Mejora la evidencia sin perder conteos de mayor calidad.
   * @param incoming observación posterior
   * @return conteos combinados o la evidencia más confiable */
  public TokenUsage refine(TokenUsage incoming) {
    Objects.requireNonNull(incoming, "incoming");
    if (quality == Quality.UNKNOWN) {
      return incoming;
    }
    if (incoming.quality == Quality.UNKNOWN) {
      return this;
    }
    if (quality != incoming.quality) {
      return quality == Quality.REPORTED ? this : incoming;
    }
    return new TokenUsage(mergeCount(inputTokens, incoming.inputTokens),
        mergeCount(outputTokens, incoming.outputTokens), quality);
  }

  private static Integer mergeCount(Integer previous, Integer incoming) {
    if (previous == null) {
      return incoming;
    }
    if (incoming == null || previous.equals(incoming)) {
      return previous;
    }
    throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
  }

  /** @return ausencia explícita de uso */
  public static TokenUsage unknown() {
    return new TokenUsage(null, null, Quality.UNKNOWN);
  }
}
