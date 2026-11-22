package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/** Esfuerzo de razonamiento que pide el copiloto de calibración.
 * @param value "none", "low", "medium" o "high"; {@code null} si no se manda nada */
public record CopilotReasoningEffort(String value) {

  /** Valores admitidos por la propiedad. */
  private static final Set<String> VALID = Set.of("none", "low", "medium", "high");

  /** Normaliza el valor y rechaza los desconocidos. */
  public CopilotReasoningEffort {
    value = normalized(value);
  }

  private static String normalized(String raw) {
    String trimmed = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    if (trimmed.isEmpty()) {
      return unsetValue();
    }
    if (!VALID.contains(trimmed)) {
      throw new IllegalArgumentException(
          "llm.calibration-copilot.reasoning-effort debe ser none, low, medium, high o vacío");
    }
    return trimmed;
  }

  private static String unsetValue() {
    return Optional.<String>empty().orElse(null);
  }

  /** @return sin esfuerzo de razonamiento: no se manda el parámetro */
  public static CopilotReasoningEffort unset() {
    return new CopilotReasoningEffort(null);
  }
}
