package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Los cinco apartados fijos de cada funcionalidad de un manual.
 */
public enum HelpBlockType {
  /** Lógica del sistema y reglas de negocio. */
  LOGICA("Cómo funciona", "logica"),
  /** Ubicación en la interfaz. */
  UBICACION("Dónde encontrarlo", "ubicacion"),
  /** Procedimiento paso a paso. */
  PROCEDIMIENTO("Paso a paso", "procedimiento"),
  /** Resultado esperado y estados del sistema. */
  RESULTADO("Qué esperar", "resultado"),
  /** Errores comunes, límites y reversibilidad. */
  ERRORES("Errores comunes, límites y reversibilidad", "errores");

  /** Etiqueta que ve la persona usuaria. */
  private final String text;

  /** Prefijo normalizado del encabezado en el manual. */
  private final String headingPrefix;

  HelpBlockType(String labelParam, String headingPrefixParam) {
    this.text = labelParam;
    this.headingPrefix = headingPrefixParam;
  }

  /**
   * @param name nombre del apartado (ej. PROCEDIMIENTO)
   * @return apartado, o vacío si el nombre no es uno de los cinco
   */
  public static Optional<HelpBlockType> fromName(String name) {
    return Arrays.stream(values()).filter(type -> type.name().equals(name)).findFirst();
  }

  /**
   * Etiqueta para mostrar.
   *
   * @return etiqueta legible
   */
  public String label() {
    return text;
  }

  /**
   * Resuelve el apartado a partir del texto de un encabezado del manual.
   *
   * @param heading texto del encabezado sin el número
   * @return apartado, o vacío si no es uno de los cinco
   */
  public static Optional<HelpBlockType> fromHeading(String heading) {
    if (heading == null) {
      return Optional.empty();
    }
    String normalized = Normalizer.normalize(heading.trim(), Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "")
        .toLowerCase(Locale.ROOT);
    for (HelpBlockType type : values()) {
      if (normalized.startsWith(type.headingPrefix)) {
        return Optional.of(type);
      }
    }
    return Optional.empty();
  }
}
