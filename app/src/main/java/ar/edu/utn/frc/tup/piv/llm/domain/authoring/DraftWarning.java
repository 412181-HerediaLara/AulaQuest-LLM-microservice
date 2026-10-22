package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.Set;

/** Advertencia del asistente sobre lo que escribió el docente.
 * @param type AMBIGUITY, ASSUMPTION, WEIGHT_INCONSISTENCY u OTHER
 * @param message explicación breve para el docente */
public record DraftWarning(String type, String message) {
  /** Tipos admitidos. */
  public static final Set<String> TYPES = Set.of("AMBIGUITY", "ASSUMPTION", "WEIGHT_INCONSISTENCY", "OTHER");
  /** Largo máximo del mensaje. */
  public static final int MAX_MESSAGE = 500;

  /** Rechaza un tipo desconocido o un mensaje vacío o largo. */
  public DraftWarning {
    if (type == null || !TYPES.contains(type)) {
      throw new InvalidAuthoringOutputException("warning type is not supported");
    }
    if (message == null || message.isBlank() || message.length() > MAX_MESSAGE) {
      throw new InvalidAuthoringOutputException("warning message must have 1 to 500 characters");
    }
  }
}
