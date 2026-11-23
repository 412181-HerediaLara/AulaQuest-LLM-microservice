package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

// Cómo es el documento que pide el alumno al crear un PDF (SDD 22, §5.3): solo
// opciones del documento, nunca del contenido, que se acuerda en el chat.
// - name: nombre de la fuente y del archivo
// - pages: cantidad de hojas aproximada
// - pageSize: tamaño de página
// - fontSize: tamaño de letra
// - cover: si lleva portada
// - toc: si lleva índice (solo con tres hojas o más)
// - sourcesList: si lleva la lista de fuentes al final
// - labelIds: etiquetas del alumno que se le ponen a la fuente
public record PdfConfig(String name, int pages, PageSize pageSize, FontSize fontSize, boolean cover, boolean toc,
    boolean sourcesList, List<UUID> labelIds) {
  /** Largo mínimo del nombre. */
  public static final int MIN_NAME_CHARS = 3;
  /** Largo máximo del nombre. */
  public static final int MAX_NAME_CHARS = 120;
  /** Hojas desde las que el índice tiene sentido. */
  public static final int MIN_PAGES_FOR_TOC = 3;
  /** Hojas mínimas de un PDF. */
  public static final int MIN_PAGES = 1;
  /** Caracteres que no van en un nombre de archivo. */
  private static final Pattern UNSAFE_FILE_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]");

  /** Tamaño de página. */
  public enum PageSize {
    /** A4 (210 × 297 mm). */
    A4,
    /** Carta (8,5 × 11 in). */
    LETTER;

    /** @param value valor del contrato
     * @return el tamaño, o vacío si no es del catálogo */
    public static Optional<PageSize> of(String value) {
      return parse(PageSize.class, value);
    }

    /** @return el valor del contrato */
    public String wire() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** Tamaño de letra del cuerpo. */
  public enum FontSize {
    /** 11 pt. */
    NORMAL(11f, 450),
    /** 13 pt. */
    LARGE(13f, 330);

    /** Puntos del cuerpo. */
    private final float pointSize;
    /** Palabras que entran en una hoja A4 de texto corrido. */
    private final int pageWords;

    FontSize(float pointsParam, int wordsPerPageParam) {
      this.pointSize = pointsParam;
      this.pageWords = wordsPerPageParam;
    }

    /** @return puntos del cuerpo */
    public float points() {
      return pointSize;
    }

    /** @return palabras que entran en una hoja de texto corrido */
    public int wordsPerPage() {
      return pageWords;
    }

    /** @param value valor del contrato
     * @return el tamaño, o vacío si no es del catálogo */
    public static Optional<FontSize> of(String value) {
      return parse(FontSize.class, value);
    }

    /** @return el valor del contrato */
    public String wire() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** Acota el nombre y deja los valores por defecto. */
  public PdfConfig {
    name = cleanName(name);
    pageSize = Objects.requireNonNullElse(pageSize, PageSize.A4);
    fontSize = Objects.requireNonNullElse(fontSize, FontSize.NORMAL);
    toc = tocFits(toc, pages);
    labelIds = List.copyOf(Objects.requireNonNullElse(labelIds, List.of()));
    if (name.length() < MIN_NAME_CHARS || name.length() > MAX_NAME_CHARS) {
      throw new IllegalArgumentException("name: de " + MIN_NAME_CHARS + " a " + MAX_NAME_CHARS + " caracteres");
    }
    if (pages < MIN_PAGES) {
      throw new IllegalArgumentException("pages: al menos 1");
    }
  }

  /** @return el nombre del archivo, sin caracteres que rompan una descarga, con
   *     extensión .pdf */
  public String fileName() {
    return fileNameOf(name);
  }

  /** @param name nombre de la fuente
   * @return el nombre del archivo que se descarga */
  public static String fileNameOf(String name) {
    String base = UNSAFE_FILE_CHARS.matcher(name == null ? "" : name).replaceAll("-").strip();
    if (base.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
      base = base.substring(0, base.length() - ".pdf".length()).strip();
    }
    return (base.isEmpty() ? "resumen" : base) + ".pdf";
  }

  // Espacios repetidos se juntan en uno.
  private static String cleanName(String name) {
    return name == null ? "" : name.replaceAll("\\s+", " ").strip();
  }

  // El índice solo tiene sentido desde tres hojas.
  private static boolean tocFits(boolean toc, int pages) {
    return toc && pages >= MIN_PAGES_FOR_TOC;
  }

  private static <E extends Enum<E>> Optional<E> parse(Class<E> type, String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException unknown) {
      return Optional.empty();
    }
  }
}
