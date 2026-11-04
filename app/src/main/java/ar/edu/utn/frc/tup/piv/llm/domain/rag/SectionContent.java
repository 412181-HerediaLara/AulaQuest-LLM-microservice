package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/**
 * Contenido de una sección editorial provisto directamente en el evento (SDD 10).
 *
 * @param format formato del texto (HTML o MARKDOWN)
 * @param text contenido textual no nulo
 */
public record SectionContent(Format format, String text) {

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
    Format parsedFormat = Format.HTML.name().equalsIgnoreCase(format) ? Format.HTML : Format.MARKDOWN;
    return new SectionContent(parsedFormat, text);
  }

  /**
   * Formatos soportados para el texto de la sección.
   */
  public enum Format {
    /** Documento HTML. */
    HTML,
    /** Documento Markdown. */
    MARKDOWN
  }
}
