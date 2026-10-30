package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Idioma en que el tutor debe responder un turno. Se decide acá, de forma
 * determinística, porque el modelo no cumple la regla "respondé en el idioma
 * del alumno" cuando todo su prompt está en español: contesta en español
 * preguntas hechas en inglés. Cuenta palabras funcionales propias de cada
 * idioma en el mensaje del alumno; si el mensaje es solo código, muy corto o
 * empata, usa el idioma de la plataforma. */
public final class ResponseLanguage {
  /** Español. */
  public static final String SPANISH = "es";
  /** Inglés. */
  public static final String ENGLISH = "en";
  /** Portugués. */
  public static final String PORTUGUESE = "pt";

  /** Coincidencias mínimas para dar por detectado un idioma: como las marcas
   * son exclusivas de cada idioma, una sola sin empate ya es evidencia
   * ("How do I sort a list?" tiene solo "how"; "i" no es marca porque suele
   * ser el nombre de una variable). */
  private static final int MIN_HITS = 1;
  /** Bloques de código entre triple comilla invertida. */
  private static final Pattern CODE_BLOCK = Pattern.compile("```.*?```", Pattern.DOTALL);
  /** Código en línea entre comillas invertidas. */
  private static final Pattern INLINE_CODE = Pattern.compile("`[^`]*`");
  /** Texto citado: suele ser un mensaje de error copiado, no el idioma del
   * alumno. La comilla simple no puede estar pegada a letras ("don't"). */
  private static final Pattern QUOTED =
      Pattern.compile("\"[^\"\\n]*\"|“[^”\\n]*”|«[^»\\n]*»|(?<!\\p{L})'[^'\\n]*'(?!\\p{L})");
  /** Línea de una traza ({@code at com.x.Y.m(Y.java:3)}, {@code ... 2 more}). */
  private static final Pattern TRACE_LINE =
      Pattern.compile("(?m)^\\s*(?:at\\s+[\\w$.]+\\(|\\.\\.\\.\\s*\\d+\\s+more\\b).*$");
  /** Encabezados de traza: desde ahí hasta el fin de la línea se ignora. */
  private static final List<String> TRACE_HEADERS = List.of("Exception in thread", "Caused by:");
  /** Sufijos de un nombre de excepción ({@code NullPointerException}). */
  private static final List<String> EXCEPTION_SUFFIXES = List.of("Exception", "Error");
  /** Símbolos que delatan un token de código ({@code a[5]}, {@code x=1;}). */
  private static final String CODE_SYMBOLS = ";{}=()[]<>";
  /** Caracteres analizados como máximo: alcanza para decidir el idioma y
   * acota el costo ante un texto enorme pegado por el alumno. */
  private static final int MAX_SCANNED_CHARS = 2000;
  /** Separador de tokens. */
  private static final Pattern WHITESPACE = Pattern.compile("\\s+");
  /** Separador de palabras. */
  private static final Pattern NON_LETTERS = Pattern.compile("[^\\p{L}]+");
  /** Marcas diacríticas que quedan al descomponer el texto. */
  private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");

  /** Palabras funcionales que solo aparecen en uno de los tres idiomas (sin
   * tildes). Se excluyen las compartidas ("que", "de", "como", "no", "do",
   * "mas", "porque", "algo", "nos", "da", "o", "has"...) y las palabras clave
   * de código ("if", "for", "this", "in", "from", "where", "get", "using"...)
   * y marcas portuguesas ambiguas en español ("dos", "pelo", "pela"). */
  private static final Map<String, Set<String>> MARKERS =
      Map.of(
          ENGLISH,
          Set.of(
              "the", "is", "are", "how", "what", "why", "does", "did", "my", "you", "your",
              "it", "its", "of", "to", "and", "with", "that", "when", "which", "can",
              "should", "would", "not", "never", "an", "am", "be", "have", "there",
              "about", "or", "between", "who", "will", "doesn",
              "isn", "want", "need", "help", "understand", "please"),
          SPANISH,
          Set.of(
              "el", "la", "los", "las", "y", "del", "al", "lo", "mi", "mis", "pero",
              "una", "un", "en", "es", "cual", "cuales", "estoy", "tengo", "hay", "puedo",
              "sin", "tambien", "cuando", "donde", "diferencia", "esto", "eso",
              "hago", "entiendo", "necesito", "quiero", "deberia", "ayuda", "yo",
              "ejercicio", "bucle", "ciclo"),
          PORTUGUESE,
          Set.of(
              "os", "um", "uma", "das", "na", "nas", "em", "eu",
              "meu", "minha", "voce", "nao", "e", "qual", "quais", "quando", "onde",
              "estou", "tenho", "posso", "sem", "mais", "tambem", "isso", "isto", "ele",
              "ela", "com", "seu", "sua", "diferenca", "faco", "entendo",
              "preciso", "quero", "deveria", "ajuda", "algum", "exercicio"));

  private ResponseLanguage() { }

  /** @param studentMessage mensaje del alumno, puede ser {@code null}
   * @param platformLanguage idioma de la plataforma ({@code es}, {@code en}
   *     o {@code pt})
   * @return {@code es}, {@code en} o {@code pt}: el idioma detectado en el
   *     mensaje, o el de la plataforma si no alcanza para decidir */
  public static String resolve(String studentMessage, String platformLanguage) {
    return resolve(studentMessage, List.of(), platformLanguage);
  }

  /** Si el mensaje no alcanza, sigue el de los mensajes anteriores del alumno.
   * @param studentMessage mensaje del alumno, puede ser {@code null}
   * @param previousStudentMessages mensajes anteriores, del más reciente
   * @param platformLanguage idioma de la plataforma ({@code es}, {@code en}
   *     o {@code pt})
   * @return {@code es}, {@code en} o {@code pt} */
  public static String resolve(
      String studentMessage, List<String> previousStudentMessages, String platformLanguage) {
    String detected = detect(studentMessage);
    for (int i = 0; detected == null && i < previousStudentMessages.size(); i++) {
      detected = detect(previousStudentMessages.get(i));
    }
    if (detected != null) {
      return detected;
    }
    if (ENGLISH.equalsIgnoreCase(platformLanguage)) {
      return ENGLISH;
    }
    return PORTUGUESE.equalsIgnoreCase(platformLanguage) ? PORTUGUESE : SPANISH;
  }

  /** @param text mensaje del alumno, puede ser {@code null}
   * @return el idioma con más marcas, o {@code null} si no alcanza o empata */
  private static String detect(String text) {
    if (text == null || text.isBlank()) {
      return null;
    }
    String best = null;
    int bestHits = 0;
    boolean tie = false;
    var words = words(text);
    for (var entry : MARKERS.entrySet()) {
      int hits = 0;
      for (String word : words) {
        if (entry.getValue().contains(word)) {
          hits++;
        }
      }
      if (hits > bestHits) {
        best = entry.getKey();
        bestHits = hits;
        tie = false;
      } else if (hits == bestHits && hits > 0) {
        tie = true;
      }
    }
    return bestHits >= MIN_HITS && !tie ? best : null;
  }

  /** Palabras del texto sin código, en minúsculas y sin tildes.
   * @param text mensaje del alumno
   * @return las palabras en orden */
  private static String[] words(String text) {
    String scanned =
        text.length() > MAX_SCANNED_CHARS ? text.substring(0, MAX_SCANNED_CHARS) : text;
    String prose = CODE_BLOCK.matcher(scanned).replaceAll(" ");
    prose = INLINE_CODE.matcher(prose).replaceAll(" ");
    prose = TRACE_LINE.matcher(prose).replaceAll(" ");
    prose = QUOTED.matcher(prose).replaceAll(" ");
    var kept = new StringBuilder();
    for (String line : prose.split("\n")) {
      kept.append(proseOf(line)).append('\n');
    }
    String plain =
        DIACRITICS
            .matcher(Normalizer.normalize(kept, Normalizer.Form.NFD))
            .replaceAll("")
            .toLowerCase(Locale.ROOT);
    return NON_LETTERS.split(plain.trim());
  }

  /** Recorre la línea una sola vez: corta en el primer encabezado de traza o
   * nombre de excepción (lo que sigue es su mensaje, en inglés) y descarta los
   * tokens de código.
   * @param line una línea del mensaje
   * @return los tokens de prosa de la línea */
  private static String proseOf(String line) {
    String head = line;
    for (String header : TRACE_HEADERS) {
      int at = head.indexOf(header);
      if (at >= 0) {
        head = head.substring(0, at);
      }
    }
    var out = new StringBuilder();
    boolean exceptionSeen = false;
    for (String token : WHITESPACE.split(head)) {
      exceptionSeen = exceptionSeen || isExceptionName(token);
      if (!exceptionSeen && !isCode(token)) {
        out.append(token).append(' ');
      }
    }
    return out.toString();
  }

  /** @param token palabra separada por espacios
   * @return si es un nombre de excepción, con o sin paquete y dos puntos */
  private static boolean isExceptionName(String token) {
    String name = token.endsWith(":") ? token.substring(0, token.length() - 1) : token;
    return EXCEPTION_SUFFIXES.stream()
        .anyMatch(suffix -> name.endsWith(suffix) && name.length() > suffix.length());
  }

  /** @param token palabra separada por espacios
   * @return si contiene algún símbolo de código */
  private static boolean isCode(String token) {
    return token.chars().anyMatch(c -> CODE_SYMBOLS.indexOf(c) >= 0);
  }
}
