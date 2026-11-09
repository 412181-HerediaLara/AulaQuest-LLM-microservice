package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.Locale;
/**
 * Alcance territorial/organizacional de un manual de ayuda.
 */
public enum HelpScope {
  /** Catálogo global compartido por toda la plataforma (sin organización). */
  PLATFORM,
  /** Manual específico perteneciente a una organización puntual. */
  ORGANIZATION;

  /**
   * Resuelve el alcance a partir de un nombre ignorando mayúsculas/minúsculas.
   *
   * @param name nombre del alcance
   * @return alcance resuelto
   */
  public static HelpScope fromName(String name) {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("El alcance no puede ser nulo ni vacío");
    }
    return valueOf(name.trim().toUpperCase(Locale.ROOT));
  }
}
