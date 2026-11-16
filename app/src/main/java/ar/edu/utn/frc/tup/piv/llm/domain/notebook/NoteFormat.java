package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import java.util.Locale;
import java.util.Optional;

/** En qué formato escribe el alumno una nota. */
public enum NoteFormat {
  /** Texto plano. */
  TXT(SupportedMediaTypes.TXT),
  /** Markdown. */
  MD(SupportedMediaTypes.MARKDOWN),
  /** HTML: el backend extrae su texto y nunca lo interpreta ni lo devuelve. */
  HTML(SupportedMediaTypes.HTML);

  /** Tipo de archivo equivalente. */
  private final String type;

  NoteFormat(String mediaTypeParam) {
    this.type = mediaTypeParam;
  }

  /** @return el tipo de archivo equivalente */
  public String mediaType() {
    return type;
  }

  /** @return el nombre que viaja por HTTP, en minúsculas */
  public String wire() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** @param value nombre del formato, sin importar mayúsculas
   * @return el formato, o vacío si no es {@code txt}, {@code md} ni {@code html} */
  public static Optional<NoteFormat> parse(String value) {
    if (value == null) {
      return Optional.empty();
    }
    String clean = value.strip().toUpperCase(Locale.ROOT);
    for (NoteFormat format : values()) {
      if (format.name().equals(clean)) {
        return Optional.of(format);
      }
    }
    return Optional.empty();
  }
}
