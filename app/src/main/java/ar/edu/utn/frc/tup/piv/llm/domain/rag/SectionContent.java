package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Locale;

/**
 * Contenido de una sección editorial provisto directamente en el evento (SDD 10).
 *
 * @param format formato del texto (HTML o MARKDOWN)
 * @param text contenido textual no nulo
 */
public record SectionContent(Format format, String text) {

  /**
   * Constructor compacto para validar invariantes del Value Object.
   */
  public SectionContent {
    if (format == null) {
      throw new IllegalArgumentException("El formato de sección no puede ser nulo");
    }
  }

  /**
   * Construye una instancia a partir del texto y la cadena de formato.
   *
   * @param text contenido textual, o {@code null}
   * @param format formato ("HTML" o "MARKDOWN"), o {@code null}
   * @return instancia de SectionContent, o {@code null} si falta alguno
   */
  public static SectionContent of(String text, String format) {
    if (text == null || format == null) {
      return null;
    }
    Format parsedFormat = Format.fromString(format);
    return new SectionContent(parsedFormat, text);
  }

  /**
   * Formatos soportados para el texto de la sección.
   */
  public enum Format {
    /** Documento HTML. */
    HTML,
    /** Documento Markdown. */
    MARKDOWN;

    /**
     * Resuelve el formato a partir de una cadena o lanza excepción si no es soportado.
     *
     * @param format cadena de formato
     * @return formato correspondiente
     * @throws IllegalArgumentException si el formato es nulo, en blanco o desconocido
     */
    public static Format fromString(String format) {
      if (format == null || format.isBlank()) {
        throw new IllegalArgumentException("El formato de sección no puede ser nulo ni vacío");
      }
      String normalized = format.trim().toUpperCase(Locale.ROOT);
      for (Format f : values()) {
        if (f.name().equals(normalized)) {
          return f;
        }
      }
      throw new IllegalArgumentException("Formato de sección no soportado: " + format);
    }
  }
}
