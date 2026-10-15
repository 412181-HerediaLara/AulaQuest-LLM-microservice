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

  /** @return ausencia explícita de uso */
  public static TokenUsage unknown() {
    return new TokenUsage(null, null, Quality.UNKNOWN);
  }
}
