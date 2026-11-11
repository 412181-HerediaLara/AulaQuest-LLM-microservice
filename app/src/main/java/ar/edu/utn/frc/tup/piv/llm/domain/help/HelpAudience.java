package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Audiencia de destinatarios de un manual de ayuda de la plataforma y de las
 * sesiones de chat correspondientes.
 */
public enum HelpAudience {
  /** Alumnos de la plataforma. */
  STUDENT,
  /** Docentes y profesores. */
  PROFESSOR,
  /** Gestores institucionales. */
  GESTOR,
  /** Administradores de organización y plataforma. */
  ADMIN;

  /**
   * Resuelve la audiencia a partir de un nombre ignorando mayúsculas/minúsculas.
   *
   * @param name nombre de la audiencia
   * @return audiencia resuelta
   * @throws IllegalArgumentException si el nombre no coincide con ninguna audiencia
   */
  public static HelpAudience fromName(String name) {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("La audiencia no puede ser nula ni vacía");
    }
    String normalized = name.trim().toUpperCase(Locale.ROOT);
    return Arrays.stream(values())
        .filter(audience -> audience.name().equals(normalized))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Audiencia no reconocida: " + name));
  }

  /**
   * Intenta resolver la audiencia sin lanzar excepción.
   *
   * @param name nombre de la audiencia
   * @return audiencia opcional
   */
  public static Optional<HelpAudience> tryParse(String name) {
    if (name == null || name.isBlank()) {
      return Optional.empty();
    }
    String normalized = name.trim().toUpperCase(Locale.ROOT);
    return Arrays.stream(values())
        .filter(audience -> audience.name().equals(normalized))
        .findFirst();
  }
}
