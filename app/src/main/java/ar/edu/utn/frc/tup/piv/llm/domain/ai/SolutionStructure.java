package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compara una respuesta con la solución esperada por estructura de código:
 * ignora comentarios, espacios, saltos de línea y los nombres elegidos para
 * variables y métodos. Mide qué parte de la solución aparece en la respuesta,
 * así también detecta una solución parcial o envuelta en otro código. */
final class SolutionStructure {
  /** Tokens seguidos que forman un fragmento comparable. */
  private static final int FRAGMENT_SIZE = 5;
  /** Tokens mínimos de la solución: una más corta se compara solo por texto. */
  private static final int MIN_TOKENS = 8;
  /** Símbolos de código mínimos: una solución en prosa no se compara acá. */
  private static final int MIN_CODE_SYMBOLS = 4;
  /** Parte de los fragmentos de la solución que alcanza para ser una fuga:
   * la mitad. Menos que eso es una pista; más, ya es la solución. */
  private static final double LEAK_RATIO = 0.5;
  /** Marcador que reemplaza a cada nombre de variable, método o tipo propio. */
  private static final String NAME = "ID";
  /** Marcador que reemplaza a cada texto entre comillas. */
  private static final String TEXT = "STR";
  /** Símbolos que distinguen al código de la prosa (no cuentan `,` ni `.`). */
  private static final String CODE_SYMBOLS = ";{}()[]=+-*/<>!&|?:%";
  /** Comentarios de línea y de bloque. */
  private static final Pattern COMMENT = Pattern.compile("//[^\\n]*|/\\*[\\s\\S]*?\\*/");
  /** Un token: palabra, número, texto entre comillas o símbolo suelto. Las
   * comillas invertidas de Markdown no son tokens. */
  private static final Pattern TOKEN =
      Pattern.compile(
          "(?<word>[\\p{L}_][\\p{L}\\p{N}_]*)|(?<number>\\d+(?:\\.\\d+)?)"
              + "|(?<text>\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')"
              + "|(?<symbol>[^\\s\\p{L}\\p{N}_`])");
  /** Comillas que pueden encerrar código citado en la respuesta. */
  private static final Pattern QUOTE = Pattern.compile("[\"'“”«»]");
  /** Palabras reservadas: se comparan tal cual, no son nombres. */
  private static final Set<String> KEYWORDS =
      Set.of(
          "abstract", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
          "continue", "def", "default", "do", "double", "elif", "else", "enum", "extends",
          "false", "final", "finally", "float", "for", "function", "if", "implements", "import",
          "in", "instanceof", "int", "interface", "let", "long", "new", "null", "package",
          "private", "protected", "public", "record", "return", "short", "static", "super",
          "switch", "this", "throw", "throws", "true", "try", "var", "void", "while");

  private SolutionStructure() { }

  /** @param response respuesta del modelo
   * @param expectedSolution solución esperada del desafío
   * @return {@code true} si la respuesta contiene la mayor parte de la
   *     estructura de la solución, aunque cambien nombres o formato */
  static boolean reveals(String response, String expectedSolution) {
    return reveals(response, expectedSolution, null);
  }

  /** Como {@link #reveals(String, String)}, pero mide contra lo que al alumno
   * le faltaba: citar su propio código no es una fuga, darle el resto sí.
   * @param response respuesta del modelo
   * @param expectedSolution solución esperada del desafío
   * @param studentMessage mensaje del alumno, puede ser null
   * @return {@code true} si la respuesta trae la mitad o más de lo que faltaba */
  static boolean reveals(String response, String expectedSolution, String studentMessage) {
    List<String> solution = tokens(expectedSolution);
    if (solution.size() < MIN_TOKENS || codeSymbols(solution) < MIN_CODE_SYMBOLS) {
      return false;
    }
    Set<String> missing = fragments(solution);
    if (studentMessage != null) {
      missing.removeAll(codeFragments(studentMessage));
    }
    Set<String> found = codeFragments(response);
    long shared = missing.stream().filter(found::contains).count();
    return !missing.isEmpty() && shared >= Math.ceil(missing.size() * LEAK_RATIO);
  }

  // Fragmentos de un texto libre. El código puede venir citado entre comillas
  // ("int x = 0; ..."): ahí todo sería un solo texto, así que también se lee
  // sin ellas.
  private static Set<String> codeFragments(String text) {
    Set<String> out = fragments(tokens(text));
    out.addAll(fragments(tokens(QUOTE.matcher(text).replaceAll(" "))));
    return out;
  }

  // Pasa el texto a tokens canónicos: sin comentarios, con cada nombre
  // reemplazado por ID y cada texto entre comillas por STR.
  private static List<String> tokens(String source) {
    List<String> out = new ArrayList<>();
    Matcher token = TOKEN.matcher(COMMENT.matcher(source).replaceAll(" "));
    while (token.find()) {
      String word = token.group("word");
      if (word != null) {
        out.add(KEYWORDS.contains(word) ? word : NAME);
      } else {
        out.add(token.group("text") == null ? token.group() : TEXT);
      }
    }
    return out;
  }

  private static long codeSymbols(List<String> tokens) {
    return tokens.stream().filter(CODE_SYMBOLS::contains).count();
  }

  // Fragmentos de FRAGMENT_SIZE tokens seguidos. Uno hecho solo de nombres
  // no distingue código de prosa, así que no se usa.
  private static Set<String> fragments(List<String> tokens) {
    Set<String> out = new HashSet<>();
    for (int start = 0; start + FRAGMENT_SIZE <= tokens.size(); start++) {
      List<String> fragment = tokens.subList(start, start + FRAGMENT_SIZE);
      if (!fragment.stream().allMatch(NAME::equals)) {
        out.add(String.join(" ", fragment));
      }
    }
    return out;
  }
}
