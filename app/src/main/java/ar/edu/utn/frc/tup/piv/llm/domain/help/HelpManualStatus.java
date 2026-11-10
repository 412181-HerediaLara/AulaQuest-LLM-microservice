package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.Locale;
/**
 * Estado del ciclo de vida de una versión de manual de ayuda en la plataforma.
 */
public enum HelpManualStatus {
  /** En proceso de extracción de texto, fragmentación y generación de embeddings. */
  INDEXING,
  /** Versión activa vigente para responder preguntas a la audiencia designada. */
  ACTIVE,
  /** Versión histórica retirada lógicamente o sustituida por una más reciente. */
  RETIRED,
  /** Versión cuya indexación falló y no llegó a activarse. */
  FAILED;

  /**
   * Resuelve el estado a partir de un nombre ignorando mayúsculas/minúsculas.
   *
   * @param name nombre del estado
   * @return estado resuelto
   */
  public static HelpManualStatus fromName(String name) {
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("El estado no puede ser nulo ni vacío");
    }
    return valueOf(name.trim().toUpperCase(Locale.ROOT));
  }
}
