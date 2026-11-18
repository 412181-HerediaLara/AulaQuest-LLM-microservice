package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Qué archivos se aceptan como fuente propia. Son los formatos con texto del
 * material del curso; las imágenes quedan afuera porque sin OCR no tienen
 * nada que leer. */
public final class NotebookUploads {
  /** Extensión (en minúsculas) → tipo de archivo. */
  private static final Map<String, String> BY_EXTENSION = Map.ofEntries(
      Map.entry("pdf", SupportedMediaTypes.PDF),
      Map.entry("doc", SupportedMediaTypes.DOC),
      Map.entry("docx", SupportedMediaTypes.DOCX),
      Map.entry("xls", SupportedMediaTypes.XLS),
      Map.entry("xlsx", SupportedMediaTypes.XLSX),
      Map.entry("ppt", SupportedMediaTypes.PPT),
      Map.entry("pptx", SupportedMediaTypes.PPTX),
      Map.entry("csv", SupportedMediaTypes.CSV),
      Map.entry("txt", SupportedMediaTypes.TXT),
      Map.entry("md", SupportedMediaTypes.MARKDOWN),
      Map.entry("html", SupportedMediaTypes.HTML));
  /** Caracteres mínimos de texto legible para que una fuente sirva. */
  public static final int MIN_TEXT_CHARS = 100;
  /** Largo máximo del nombre de una fuente. */
  public static final int MAX_NAME_CHARS = 255;

  private NotebookUploads() { }

  /** @param fileName nombre del archivo
   * @return su tipo, o vacío si no es un formato admitido */
  public static Optional<String> mediaTypeOf(String fileName) {
    if (fileName == null) {
      return Optional.empty();
    }
    int dot = fileName.lastIndexOf('.');
    String extension = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    return Optional.ofNullable(BY_EXTENSION.get(extension));
  }

  /** @return los tipos de archivo que se leen, ordenados */
  public static Set<String> acceptedTypes() {
    return new TreeSet<>(BY_EXTENSION.values());
  }

  /** @param name nombre original
   * @return el nombre sin ruta, sin espacios sobrantes y acotado al máximo */
  public static String displayName(String name) {
    String base = name == null ? "" : name.strip();
    int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
    String clean = base.substring(slash + 1).strip();
    String named = clean.isEmpty() ? "Fuente" : clean;
    return named.length() > MAX_NAME_CHARS ? named.substring(0, MAX_NAME_CHARS) : named;
  }
}
