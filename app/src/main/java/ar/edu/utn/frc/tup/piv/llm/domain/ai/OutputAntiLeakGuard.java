package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Guardarraíl de salida anti-fuga (RF-IA-20, EP-05). Portado de
 * `codigo-ejemplo/ms-evaluacion-llm/.../guard/OutputAntiLeakGuard.java` —
 * reescrito en `domain/` sin `@Component` (doc 37 §1). La solución esperada,
 * cuando exista, se le entrega solo a este guardarraíl, jamás al prompt del
 * modelo (doc 36 §5). Esta es la versión síncrona/sin streaming: el Buffer
 * Interceptor con retención de bloques token a token (PAR-11. */
public final class OutputAntiLeakGuard {
  /** Patrón de bloques de código aplicado por esta instancia. */
  private final Pattern codeBlockPattern;

  /** Reemplazo en español cuando la respuesta filtró código o la solución esperada. */
  public static final String SAFE_REPLACEMENT_ES =
      "¿Podrías intentar explicar cómo estructurarías el algoritmo con tus propias palabras "
          + "antes de que revisemos más detalles?";

  /** Reemplazo en inglés cuando la respuesta filtró código o la solución esperada. */
  public static final String SAFE_REPLACEMENT_EN =
      "Could you try explaining how you would structure the algorithm in your own words "
          + "before we review more details?";

  /** Reemplazo cuando la respuesta del modelo filtró código o coincidió con la
   * solución esperada (español por defecto). */
  public static final String SAFE_REPLACEMENT = SAFE_REPLACEMENT_ES;

  /** Reemplazo pedagógico en portugués. */
  public static final String SAFE_REPLACEMENT_PT =
      "Você poderia tentar explicar com suas próprias palavras como estruturaria o algoritmo "
          + "antes de revisarmos mais detalhes?";

  /** Lo que ve el alumno en lugar de un código largo, en `medium` (español). */
  public static final String HIDDEN_CODE_ES = "[Código oculto: intentá escribirlo vos]";

  /** Lo que ve el alumno en lugar de un código largo, en `medium` (inglés). */
  public static final String HIDDEN_CODE_EN = "[Hidden code: try writing it yourself]";

  /** Lo que ve el alumno en lugar de un código largo, en `medium`
   * (español por defecto). */
  public static final String HIDDEN_CODE = HIDDEN_CODE_ES;

  /** Lo que ve el alumno en lugar de un código largo, en `medium` (portugués). */
  public static final String HIDDEN_CODE_PT = "[Código oculto: tente escrevê-lo você mesmo]";

  /** Bloques de código delimitados por triple backtick; el grupo 1 es el
   * contenido. */
  private static final Pattern CODE_BLOCK_PATTERN =
      Pattern.compile("```[a-zA-Z]*\\n([\\s\\S]*?)```");
  /** Snippets de código inline delimitados por un solo backtick; el grupo 1 es
   * el contenido. */
  private static final Pattern INLINE_CODE_PATTERN = Pattern.compile("`([^`\n]{2,})`");
  /** Palabras clave con las que empieza una instrucción de código. */
  private static final String CODE_KEYWORDS =
      "public|private|protected|class|interface|record|def|function|fn|let|const"
          + "|var|if|for|while|return|import|package";
  /** Una línea con forma de código: empieza con una palabra clave, termina en
   * llave, o empieza como una sentencia (`int x = 0;`, `lista.add(x);`, `i++;`)
   * y termina en `;`. Una viñeta o una frase con `(n = 0);` no cuentan. */
  private static final Pattern CODE_LINE_PATTERN =
      Pattern.compile(
          "^\\s*(?:" + CODE_KEYWORDS + ")\\b|[{}]\\s*$"
              + "|^\\s*[A-Za-z_][\\w<>\\[\\].]*(?:\\s+[A-Za-z_]\\w*)?\\s*"
              + "(?:=|\\(|\\[|\\+\\+|--|[+\\-*/]=).*;\\s*$");
  /** Un snippet inline que es una instrucción: tiene `;` o llaves, es una
   * palabra clave seguida de algo más (`for` solo es un nombre), o una
   * asignación o incremento aunque no termine en `;` (`int s = 0`, `s += x`). */
  private static final Pattern INSTRUCTION_PATTERN =
      Pattern.compile(
          "[{};]|^\\s*(?:" + CODE_KEYWORDS + ")\\b\\s*\\S"
              + "|^\\s*[A-Za-z_][\\w<>\\[\\].]*(?:\\s+[A-Za-z_]\\w*)?\\s*"
              + "(?:=(?!=)|\\+\\+|--|[+\\-*/]=)");
  /** Código pegado dentro de una oración, sin backticks ni salto de línea: un
   * `for`/`if`/`while` con su condición, una declaración con tipo, una
   * acumulación o incremento, un `return` con expresión, una llamada o una
   * asignación terminadas en `;`. "Un for (o un while)" o "(n = 0);" no cuentan. */
  private static final Pattern EMBEDDED_CODE_PATTERN =
      Pattern.compile(
          "\\bfor\\s*\\((?:[^)\\n]*;|\\s*\\w+\\s+\\w+\\s*:)"
              + "|\\b(?:if|while)\\s*\\(\\s*!?[\\w.\\[\\]()]+\\s*(?:[<>]=?|[=!]=|&&|\\|\\||%)"
              + "|\\b(?:int|long|double|float|boolean|char|String|var|let|const)\\s+[A-Za-z_]\\w*\\s*=(?!=)"
              + "|\\b[A-Za-z_]\\w*\\s*[+\\-*/]=\\s*\\S|\\b[a-z_]\\w*(?:\\+\\+|--)\\s*[;)]"
              + "|\\breturn\\s+\\S+\\s*(?:;|[+\\-*/%<>=?])"
              + "|\\b[A-Za-z_]\\w*\\.[A-Za-z_]\\w*\\([^)\\n]*\\)\\s*;"
              + "|\\b[A-Za-z_][\\w.\\[\\]]*\\s*=(?!=)\\s*[\\w.\\[\\]\"']+"
              + "(?:\\s*[+\\-*/%]\\s*[\\w.\\[\\]\"']+)*\\s*;");
  /** Líneas de código que una respuesta puede tener en medium sin considerarse
   * fuga, sumando bloques, líneas sueltas e instrucciones entre backticks. Con
   * 3 ya se arma una solución chica; ocultar solo el código lo hace barato. */
  private static final int MAX_CODE_LINES = 2;
  /** Líneas seguidas con forma de código, fuera de un bloque, a partir de las
   * cuales se considera una fuga. */
  private static final int MIN_CODE_RUN = 3;

  /** Crea el guardarraíl de salida. */
  public OutputAntiLeakGuard() {
    this.codeBlockPattern = CODE_BLOCK_PATTERN;
  }

  /** Resuelve el mensaje de reemplazo según el idioma de la interacción.
   * @param language idioma ("es", "en" o "pt"); otro valor, español
   * @return reemplazo localizado */
  public static String safeReplacement(String language) {
    return Notices.pick(language, SAFE_REPLACEMENT_ES, SAFE_REPLACEMENT_EN, SAFE_REPLACEMENT_PT);
  }

  /** Resuelve el marcador de código oculto según el idioma de la interacción.
   * @param language idioma ("es", "en" o "pt"); otro valor, español
   * @return marcador de código oculto localizado */
  public static String hiddenCode(String language) {
    return Notices.pick(language, HIDDEN_CODE_ES, HIDDEN_CODE_EN, HIDDEN_CODE_PT);
  }

  /** Decide qué ve el alumno; el código no pasa en ningún nivel.
   * @param response respuesta del modelo
   * @param expectedSolution solución esperada del desafío, puede ser null
   * @param riskLevel nivel de riesgo del pedido; ya no habilita código
   * @return el veredicto, o null si la respuesta pasa tal cual */
  public Verdict review(String response, String expectedSolution, String riskLevel) {
    return review(response, expectedSolution, riskLevel, null, null);
  }

  /** Como {@link #review(String, String, String)}, sin contar el código del alumno.
   * @param response respuesta del modelo
   * @param expectedSolution solución esperada del desafío, puede ser null
   * @param riskLevel nivel de riesgo del pedido
   * @param studentMessage mensaje del alumno, puede ser null
   * @return el veredicto, o null si la respuesta pasa tal cual */
  public Verdict review(
      String response, String expectedSolution, String riskLevel, String studentMessage) {
    return review(response, expectedSolution, riskLevel, studentMessage, null);
  }

  // El tutor nunca entrega código: se detecta con la regla de `high`. En
  // `high` se reemplaza toda la respuesta; en el resto se oculta el código y la
  // explicación llega solo si ya no queda nada con forma de código.
  /** @param response respuesta del modelo
   * @param expectedSolution solución esperada
   * @param riskLevel nivel de riesgo; ya no habilita código
   * @param studentMessage mensaje del alumno
   * @param language código de idioma ("es" o "en")
   * @return el veredicto, o null si la respuesta pasa tal cual */
  public Verdict review(
      String response, String expectedSolution, String riskLevel, String studentMessage, String language) {
    String replacement = safeReplacement(language);
    String marker = hiddenCode(language);
    if (revealsExpectedSolution(response, expectedSolution, studentMessage)) {
      return new Verdict(replacement, Reason.SOLUTION);
    }
    if (!looksLikeCode(response, true)) {
      return null;
    }
    String rest = "high".equals(riskLevel) ? "" : hideCode(response, marker, true);
    String withoutMarkers = rest.replace(marker, "");
    return withoutMarkers.isBlank() || looksLikeCode(withoutMarkers, true)
        ? new Verdict(replacement, Reason.CODE)
        : new Verdict(rest, Reason.CODE_HIDDEN);
  }

  /** Lo que ve el alumno cuando actúa el guardarraíl, y por qué.
   * @param message texto que reemplaza a la respuesta del modelo
   * @param reason motivo */
  public record Verdict(String message, Reason reason) { }

  /** Motivo por el que actuó el guardarraíl de salida. */
  public enum Reason {
    /** La respuesta contenía la solución esperada: se reemplazó toda. */
    SOLUTION,
    /** La respuesta tenía forma de código: se reemplazó toda. */
    CODE,
    /** Se ocultó solo el código y la explicación llegó al alumno. */
    CODE_HIDDEN
  }

  /** @param response respuesta del modelo a evaluar
   * @param expectedSolution solución esperada del desafío
   * @return {@code true} si la respuesta filtra la solución o, con la regla de
   *     medium, tiene forma de código */
  public boolean containsLeak(String response, String expectedSolution) {
    return revealsExpectedSolution(response, expectedSolution) || looksLikeCode(response, false);
  }

  /** Coincidencia con la solución esperada. Corre en <b>todos</b> los niveles
   * de riesgo: que el alumno declare `low` no puede habilitar que le
   * devolvamos la solución del desafío. Decidido en la integración main↔dev.
   * @param response respuesta del modelo a evaluar
   * @param expectedSolution solución esperada del desafío
   * @return {@code true} si la contiene, por texto o por estructura */
  public boolean revealsExpectedSolution(String response, String expectedSolution) {
    return revealsExpectedSolution(response, expectedSolution, null);
  }

  /** Igual que {@link #revealsExpectedSolution(String, String)}, descontando de
   * la comparación por estructura lo que el alumno ya escribió.
   * @param response respuesta del modelo a evaluar
   * @param expectedSolution solución esperada del desafío
   * @param studentMessage mensaje del alumno, puede ser null
   * @return {@code true} si la contiene, por texto o por estructura */
  public boolean revealsExpectedSolution(
      String response, String expectedSolution, String studentMessage) {
    if (response == null || response.isBlank()) {
      return false;
    }
    if (expectedSolution == null || expectedSolution.isBlank()) {
      return false;
    }
    return normalized(response).contains(normalized(expectedSolution))
        || SolutionStructure.reveals(response, expectedSolution, studentMessage);
  }

  /** Forma de código (no se usa en `low`). `medium` deja pasar nombres y hasta
   * 2 líneas de código en toda la respuesta; `high`, solo nombres.
   * @param response respuesta del modelo a evaluar
   * @param strict {@code true} para la regla de `high`
   * @return {@code true} si la respuesta tiene forma de código */
  public boolean looksLikeCode(String response, boolean strict) {
    if (response == null || response.isBlank()) {
      return false;
    }
    if (!strict) {
      return !hideCode(response).equals(response);
    }
    if (codeBlockPattern.matcher(response).find()) {
      return true;
    }
    var inline = INLINE_CODE_PATTERN.matcher(response);
    while (inline.find()) {
      if (INSTRUCTION_PATTERN.matcher(inline.group(1)).find()) {
        return true;
      }
    }
    return response.lines().anyMatch(OutputAntiLeakGuard::isCodeLine)
        || EMBEDDED_CODE_PATTERN.matcher(response).find();
  }

  /** Regla de `medium`: oculta el código y deja la explicación. Si la
   * respuesta suma más de 2 líneas de código (bloques y sueltas) oculta todo
   * el código; si no, solo una racha de 3 o más líneas fuera de un bloque.
   * @param response respuesta del modelo
   * @return la respuesta con el código oculto, o la misma si no había nada */
  public String hideCode(String response) {
    return hideCode(response, HIDDEN_CODE);
  }

  /** Regla de `medium` con marcador de código oculto según idioma.
   * @param response respuesta del modelo
   * @param marker texto que sustituye al bloque o línea de código oculto
   * @return la respuesta con el código oculto */
  public String hideCode(String response, String marker) {
    return hideCode(response, marker, false);
  }

  // Con all, oculta todo el código aunque no pase de 2 líneas.
  private String hideCode(String response, String marker, boolean all) {
    if (response == null || response.isBlank()) {
      return response;
    }
    String effectiveMarker = marker != null ? marker : HIDDEN_CODE;
    boolean hideAll = all || totalCodeLines(response) > MAX_CODE_LINES;
    int minRun = hideAll ? 1 : MIN_CODE_RUN;
    var block = codeBlockPattern.matcher(response);
    var out = new StringBuilder();
    int proseStart = 0;
    while (block.find()) {
      out.append(hideProse(response.substring(proseStart, block.start()), hideAll, minRun, effectiveMarker))
          .append(hideAll ? effectiveMarker : block.group());
      proseStart = block.end();
    }
    out.append(hideProse(response.substring(proseStart), hideAll, minRun, effectiveMarker));
    String hidden = out.toString();
    return hidden.equals(response) ? response : hidden;
  }

  // Suma las líneas de todos los bloques, las sueltas y cada instrucción entre
  // backticks: repartir el código en pedazos chicos no lo hace pasar.
  private long totalCodeLines(String response) {
    long total = 0;
    var block = codeBlockPattern.matcher(response);
    while (block.find()) {
      total += codeLines(block.group(1));
    }
    String prose = codeBlockPattern.matcher(response).replaceAll("\n");
    long inlineInstructions =
        INLINE_CODE_PATTERN.matcher(prose).results()
            .filter(inline -> INSTRUCTION_PATTERN.matcher(inline.group(1)).find())
            .count();
    return total + inlineInstructions + prose.lines().filter(OutputAntiLeakGuard::isCodeLine).count();
  }

  // Texto fuera de los bloques: oculta las rachas de código y, si hay que
  // ocultar todo, también cada instrucción entre backticks.
  private static String hideProse(String prose, boolean hideAll, int minRun, String marker) {
    String runsHidden = CodeRunHider.hideCodeRuns(prose, minRun, marker, OutputAntiLeakGuard::isCodeLine);
    if (!hideAll) {
      return runsHidden;
    }
    return INLINE_CODE_PATTERN.matcher(runsHidden).replaceAll(
        inline -> INSTRUCTION_PATTERN.matcher(inline.group(1)).find()
            ? Matcher.quoteReplacement(marker)
            : Matcher.quoteReplacement(inline.group()));
  }

  private static boolean isCodeLine(String line) {
    return !line.isBlank() && CODE_LINE_PATTERN.matcher(line).find();
  }

  private static long codeLines(String blockBody) {
    return blockBody.lines().filter(line -> !line.isBlank()).count();
  }

  private String normalized(String value) {
    return value.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
  }
}
