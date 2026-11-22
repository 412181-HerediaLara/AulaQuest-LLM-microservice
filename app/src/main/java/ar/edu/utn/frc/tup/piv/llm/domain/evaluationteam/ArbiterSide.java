package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.Locale;
import java.util.Optional;

/** Lado del equipo al que el árbitro le da la razón en una dimensión. */
public enum ArbiterSide {
  /** El evaluador A. */
  A,
  /** El evaluador B. */
  B;

  /** @param value valor recibido del modelo, sin distinguir mayúsculas
   * @return el lado, o vacío si no es A ni B */
  public static Optional<ArbiterSide> parse(String value) {
    if (value == null) {
      return Optional.empty();
    }
    String normalized = value.trim().toUpperCase(Locale.ROOT);
    for (ArbiterSide side : values()) {
      if (side.name().equals(normalized)) {
        return Optional.of(side);
      }
    }
    return Optional.empty();
  }
}
