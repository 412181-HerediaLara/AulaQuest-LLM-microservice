package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

import java.util.Locale;
import java.util.Optional;

/** Nivel o ancla que un evaluador elige para una dimensión: los tres niveles de
 * las anclas de la rúbrica. */
public enum EvaluationLevel {
  /** Ancla baja. */
  LOW,
  /** Ancla media. */
  MEDIUM,
  /** Ancla alta. */
  HIGH;

  /** @return el valor en el cable, en minúscula ({@code low}, {@code medium} o
   *     {@code high})
   */
  public String wire() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** @param value valor recibido del modelo, sin distinguir mayúsculas
   * @return el nivel, o vacío si no es uno de los tres */
  public static Optional<EvaluationLevel> parse(String value) {
    if (value == null) {
      return Optional.empty();
    }
    String normalized = value.trim().toUpperCase(Locale.ROOT);
    for (EvaluationLevel level : values()) {
      if (level.name().equals(normalized)) {
        return Optional.of(level);
      }
    }
    return Optional.empty();
  }
}
