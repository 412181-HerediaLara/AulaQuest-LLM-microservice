package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Filtro de dominio puro para identificar ruido estructural en el RAG:
 * portadas, tablas de contenido / índices y fragmentos de bajo valor.
 */
public final class StructuralNoiseFilter {

  /** Número de primera página del documento donde se ubican las portadas. */
  private static final int FIRST_PAGE = 1;

  /** Mínimo de palabras informativas para una oración narrativa completa. */
  private static final int MIN_SENTENCE_WORDS = 5;

  /** Mínimo de oraciones para considerar que una página tiene prosa. */
  private static final int MIN_NARRATIVE_SENTENCES = 2;

  /** Mínimo de líneas de índice con puntos guía para identificar un TOC. */
  private static final int MIN_LEADER_DOT_LINES = 2;

  /** Mínimo de líneas numeradas para identificar un TOC sin puntos guía. */
  private static final int MIN_TOC_ENTRY_LINES = 3;

  /** Máximo de palabras informativas de una portada: solo lleva institución,
   * título, autor y fecha. Un enunciado de trabajo práctico tiene más. */
  private static final int MAX_COVER_INFORMATIVE_WORDS = 30;

  /** Ítems de lista desde los que una página tiene consignas y no es portada. */
  private static final int MIN_LIST_ITEMS = 2;

  /** Línea que abre un ítem de lista: viñeta, número o letra con punto o paréntesis. */
  private static final Pattern LIST_ITEM = Pattern.compile(
      "^\\s*([-•*▪●]|\\d{1,2}[.)]|[a-z][.)])\\s+\\S", Pattern.CASE_INSENSITIVE);

  /** Mínimo de palabras de contenido para un fragmento con valor útil. */
  public static final int DEFAULT_MIN_INFORMATIVE_WORDS = 15;

  /** Longitud mínima de una palabra para ser considerada de contenido. */
  private static final int MIN_WORD_CHARS = 3;

  /** Marcas diacríticas a descartar en la normalización. */
  private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");

  /** Delimitador de tokens no alfanuméricos. */
  private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");

  /** Delimitador de oraciones que terminan en punto, exclamación o cierre. */
  private static final Pattern SENTENCE_SPLIT = Pattern.compile("[.!?]+(\\s+|$)");

  /** Marcadores de portada institucional o encabezado de material. */
  private static final Pattern COVER_MARKERS = Pattern.compile(
      "\\b(universidad|facultad|regional|catedra|cátedra|"
          + "profesor|profesora|docente|docentes|titular|adjunto|"
          + "guia de trabajos practicos|guía de trabajos prácticos|"
          + "apunte de catedra|apunte de cátedra|trabajo practico|"
          + "trabajos practicos|departamento|ciclo lectivo|ano lectivo|"
          + "año lectivo|cuatrimestre|semestre|autor|autores|"
          + "editorial|rectorado|decano|decana|instituto)\\b",
      Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

  /** Años de publicación o ciclo lectivo típicos en portadas. */
  private static final Pattern YEAR = Pattern.compile("\\b(19|20)\\d{2}\\b");

  /** Encabezados explícitos de tabla de contenidos o índice general. */
  private static final Pattern TOC_HEADING = Pattern.compile(
      "(?im)^\\s*#*\\s*(índice|indice|tabla\\s+de\\s+contenidos?|"
          + "tabla\\s+de\\s+contenido|sumario|table\\s+of\\s+contents)"
          + "(\\s+(general|tem[aá]tico|anal[ií]tico))?\\s*[:.-]?\\s*$",
      Pattern.UNICODE_CASE);

  /** Guía de puntos o guiones que conducen a un número de página. */
  private static final Pattern LEADER_DOTS_LINE = Pattern.compile(
      ".*?(\\.{3,}|…{2,}|_{3,}|-{3,})\\s*(p[aá]g\\.?\\s*)?\\d+\\s*$",
      Pattern.CASE_INSENSITIVE);

  /** Formato de entrada de índice con título y número de página. */
  private static final Pattern TOC_ENTRY_LINE = Pattern.compile(
      "^\\s*(\\d+(\\.\\d+)*|[A-ZIVXLCDM]+\\.?|unidad\\s+\\d+|cap[ií]tulo\\s+\\d+|m[oó]dulo\\s+\\d+)"
          + "\\s+.+?\\s+(p[aá]g\\.?\\s*)?\\d+\\s*$",
      Pattern.CASE_INSENSITIVE);

  /** Disclaimers legales, licencias y páginas vacías estándar. */
  private static final Pattern BOILERPLATE_MARKERS = Pattern.compile(
      "\\b(todos los derechos reservados|prohibida (su|la) reproducci[oó]n|"
          + "all rights reserved|intencionalmente en blanco|"
          + "this page intentionally left blank|reproducci[oó]n total o parcial|"
          + "derechos de autor)\\b",
      Pattern.CASE_INSENSITIVE);

  /** Palabras vacías del español que no computan como contenido útil. */
  private static final Set<String> STOPWORDS = Set.of(
      "a", "al", "algo", "ante", "con", "como", "de", "del", "el", "ella", "en", "es", "esa",
      "ese", "esta", "este", "la", "las", "lo", "los", "mas", "me", "mi", "no", "o", "para",
      "pero", "por", "que", "se", "si", "sin", "sobre", "son", "su", "sus", "te", "un", "una",
      "uno", "y", "ya");

  private StructuralNoiseFilter() { }

  /**
   * Determina si un fragmento corresponde a ruido estructural.
   *
   * @param chunk fragmento documental a evaluar
   * @return {@code true} si el fragmento debe descartarse del RAG
   */
  public static boolean isStructuralNoise(DocumentChunk chunk) {
    if (chunk == null) {
      return true;
    }
    // Figuras y diagramas conservan su valor explicativo propio
    if (isVisualArtifact(chunk)) {
      return false;
    }
    String content = chunk.contentText();
    if (content == null) {
      return false;
    }
    if (content.isBlank()) {
      return true;
    }
    boolean isTable = "TABLE".equalsIgnoreCase(chunk.pageType());
    if (isTable) {
      return isTableOfContents(content) || isBoilerplate(content);
    }
    return isCover(content, chunk.pageNumber())
        || isTableOfContents(content)
        || isBoilerplate(content);
  }

  /**
   * Determina si un texto corresponde a la portada de un documento.
   *
   * @param text texto del fragmento
   * @param pageNumber número de página física
   * @return {@code true} si corresponde a portada
   */
  public static boolean isCover(String text, int pageNumber) {
    if (pageNumber != FIRST_PAGE || text == null || text.isBlank()) {
      return false;
    }
    // Prosa completa indica capítulo directo y no portada. Las consignas en
    // lista o un texto largo tampoco: un enunciado de trabajo práctico en la
    // primera página suele traer fecha y "trabajo práctico" sin oraciones.
    if (hasNarrativeProse(text)
        || listItems(text) >= MIN_LIST_ITEMS
        || countInformativeWords(text) > MAX_COVER_INFORMATIVE_WORDS) {
      return false;
    }
    String normalized = normalize(text);
    return COVER_MARKERS.matcher(normalized).find() || YEAR.matcher(normalized).find();
  }

  /**
   * Determina si el texto corresponde a un índice o tabla de contenidos.
   *
   * @param text texto del fragmento
   * @return {@code true} si es una tabla de contenidos
   */
  public static boolean isTableOfContents(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    String[] lines = text.split("\\r?\\n");
    int leaderDotLines = 0;
    int tocEntryLines = 0;
    for (String line : lines) {
      String stripped = line.strip();
      if (stripped.isEmpty()) {
        continue;
      }
      if (LEADER_DOTS_LINE.matcher(stripped).matches()) {
        leaderDotLines++;
      } else if (TOC_ENTRY_LINE.matcher(stripped).matches()) {
        tocEntryLines++;
      }
    }
    if (leaderDotLines >= MIN_LEADER_DOT_LINES) {
      return true;
    }
    if (tocEntryLines >= MIN_TOC_ENTRY_LINES && !hasNarrativeProse(text)) {
      return true;
    }
    if (TOC_HEADING.matcher(text).find()) {
      // Con encabezado explícito, basta una entrada o carecer de narrativa
      return leaderDotLines > 0 || tocEntryLines > 0 || !hasNarrativeProse(text);
    }
    return false;
  }

  /**
   * Determina si el fragmento contiene solo avisos legales o páginas vacías.
   *
   * @param text texto del fragmento
   * @return {@code true} si es boilerplate descartable
   */
  public static boolean isBoilerplate(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    String normalized = normalize(text);
    return BOILERPLATE_MARKERS.matcher(normalized).find() && !hasNarrativeProse(text);
  }

  /**
   * Verifica si el texto contiene prosa narrativa suficiente.
   *
   * @param text texto a evaluar
   * @return {@code true} si contiene oraciones explicativas completas
   */
  public static boolean hasNarrativeProse(String text) {
    if (text == null || text.isBlank()) {
      return false;
    }
    String[] sentences = SENTENCE_SPLIT.split(text);
    int narrativeCount = 0;
    for (String sentence : sentences) {
      long words = Arrays.stream(NON_WORD.split(sentence.strip()))
          .filter(w -> !w.isBlank())
          .count();
      if (words >= MIN_SENTENCE_WORDS) {
        narrativeCount++;
      }
    }
    return narrativeCount >= MIN_NARRATIVE_SENTENCES;
  }

  /**
   * Cuenta las palabras significativas excluyendo stopwords.
   *
   * @param text texto de entrada
   * @return cantidad de palabras informativas
   */
  public static long countInformativeWords(String text) {
    if (text == null || text.isBlank()) {
      return 0;
    }
    String normalized = normalize(text);
    return Arrays.stream(NON_WORD.split(normalized))
        .filter(word -> word.length() >= MIN_WORD_CHARS && !STOPWORDS.contains(word))
        .count();
  }

  private static long listItems(String text) {
    return Arrays.stream(text.split("\\r?\\n"))
        .filter(line -> LIST_ITEM.matcher(line).find())
        .count();
  }

  private static boolean isVisualArtifact(DocumentChunk chunk) {
    String pageType = chunk.pageType();
    return pageType != null
        && ("DIAGRAM".equalsIgnoreCase(pageType) || "FIGURE".equalsIgnoreCase(pageType));
  }

  private static String normalize(String text) {
    String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
    return DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
  }
}
