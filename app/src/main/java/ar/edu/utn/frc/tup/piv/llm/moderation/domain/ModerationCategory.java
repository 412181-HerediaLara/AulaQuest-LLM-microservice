package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Locale;
import java.util.Map;

/** Categoría pública de un bloqueo (contrato, sección 6.2). Es informativa y
 * solo para docente y ADMIN: nunca se le muestra al alumno. Dominio puro. */
public enum ModerationCategory {
  /** Insultos y discurso de odio o discriminatorio. */
  OFFENSIVE,
  /** Acoso y hostigamiento dirigido; doxxing. */
  HARASSMENT,
  /** Amenazas, incluso veladas, y coacción. */
  THREAT,
  /** Contenido o acoso sexual. */
  SEXUAL,
  /** Violencia explícita. */
  VIOLENCE,
  /** Autolesión o suicidio: el docente tiene que enterarse. */
  SELF_HARM,
  /** El proveedor marcó el mensaje sin una categoría reconocible. */
  OTHER;

  /** Nombre normalizado de cada proveedor → categoría pública. */
  private static final Map<String, ModerationCategory> BY_PROVIDER =
      Map.ofEntries(
          Map.entry("HARASSMENT", HARASSMENT),
          Map.entry("HARASSMENT_THREATENING", THREAT),
          Map.entry("HATE", OFFENSIVE),
          Map.entry("HATE_THREATENING", THREAT),
          Map.entry("VIOLENCE", VIOLENCE),
          Map.entry("VIOLENCE_GRAPHIC", VIOLENCE),
          Map.entry("SELF_HARM", SELF_HARM),
          Map.entry("SELF_HARM_INTENT", SELF_HARM),
          Map.entry("SELF_HARM_INSTRUCTIONS", SELF_HARM),
          Map.entry("SEXUAL", SEXUAL),
          Map.entry("SEXUAL_MINORS", SEXUAL),
          Map.entry("INSULT", OFFENSIVE),
          Map.entry("DOXXING", HARASSMENT),
          Map.entry("THREAT", THREAT),
          Map.entry("COERCION", THREAT),
          Map.entry("OFFENSIVE", OFFENSIVE),
          Map.entry("OTHER", OTHER));

  /** Una categoría que no conocemos no se inventa: es OTHER. No pensado para
   * extensión.
   * @param raw categoría como la devolvió el proveedor (omni o safeguard)
   * @return la categoría pública */
  public static ModerationCategory fromProvider(String raw) {
    if (raw == null) {
      return OTHER;
    }
    String key =
        raw.strip().replaceAll("[^A-Za-z]+", "_").replaceAll("^_+|_+$", "").toUpperCase(Locale.ROOT);
    return BY_PROVIDER.getOrDefault(key, OTHER);
  }
}
