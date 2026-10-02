package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

  /** Reemplazo cuando la respuesta del modelo filtró código o coincidió con la
   * solución esperada. */
  public static final String SAFE_REPLACEMENT =
      "¿Podrías intentar explicar cómo estructurarías el algoritmo con tus propias palabras "
          + "antes de que revisemos más detalles?";

  /** Lo que ve el alumno en lugar de un código largo, en `medium`. */
  public static final String HIDDEN_CODE = "[Código oculto: intentá escribirlo vos]";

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
  /** Una línea con forma de código: empieza con una palabra clave o termina en
   * un terminador típico. */
  private static final Pattern CODE_LINE_PATTERN =
      Pattern.compile("^\\s*(?:" + CODE_KEYWORDS + ")\\b|[{};]\\s*$");
  /** Un snippet inline que es una instrucción y no solo un nombre. */
  private static final Pattern INSTRUCTION_PATTERN =
      Pattern.compile("[{};]|^\\s*(?:" + CODE_KEYWORDS + ")\\b");
  /** Líneas de código que un bloque puede tener en medium sin considerarse
   * fuga. */
  private static final int MAX_BLOCK_LINES = 3;
  /** Líneas seguidas con forma de código, fuera de un bloque, a partir de las
   * cuales se considera una fuga. */
  private static final int MIN_CODE_RUN = 3;

  /** Crea el guardarraíl de salida. */
  public OutputAntiLeakGuard() {
    this.codeBlockPattern = CODE_BLOCK_PATTERN;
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
   * @return {@code true} si la respuesta normalizada contiene la solución */
  public boolean revealsExpectedSolution(String response, String expectedSolution) {
    if (response == null || response.isBlank()) {
      return false;
    }
    if (expectedSolution == null || expectedSolution.isBlank()) {
      return false;
    }
    return normalized(response).contains(normalized(expectedSolution));
  }

  /** Forma de código (no se usa en `low`). `medium` deja pasar nombres,
   * snippets y bloques de hasta 3 líneas; `high`, solo nombres.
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
    return !hideCodeRuns(response).equals(response);
  }

  /** Regla de `medium`: oculta el código largo y deja la explicación. Cambia
   * por {@link #HIDDEN_CODE} cada bloque de más de 3 líneas y cada racha de 3
   * o más líneas con forma de código fuera de un bloque.
   * @param response respuesta del modelo
   * @return la respuesta con el código oculto, o la misma si no había nada */
  public String hideCode(String response) {
    if (response == null || response.isBlank()) {
      return response;
    }
    var block = codeBlockPattern.matcher(response);
    var out = new StringBuilder();
    int proseStart = 0;
    while (block.find()) {
      out.append(hideCodeRuns(response.substring(proseStart, block.start())))
          .append(codeLines(block.group(1)) > MAX_BLOCK_LINES ? HIDDEN_CODE : block.group());
      proseStart = block.end();
    }
    out.append(hideCodeRuns(response.substring(proseStart)));
    String hidden = out.toString();
    return hidden.equals(response) ? response : hidden;
  }

  private static long codeLines(String blockBody) {
    return blockBody.lines().filter(line -> !line.isBlank()).count();
  }

  // Las líneas en blanco no cortan la racha: separar el código con líneas
  // vacías no lo hace pasar.
  private static String hideCodeRuns(String text) {
    List<String> out = new ArrayList<>();
    List<String> run = new ArrayList<>();
    int codeCount = 0;
    boolean hidden = false;
    for (String line : text.split("\\R", -1)) {
      if (!line.isBlank() && CODE_LINE_PATTERN.matcher(line).find()) {
        run.add(line);
        codeCount++;
      } else if (line.isBlank() && !run.isEmpty()) {
        run.add(line);
      } else {
        hidden |= flushRun(run, codeCount, out);
        codeCount = 0;
        out.add(line);
      }
    }
    hidden |= flushRun(run, codeCount, out);
    return hidden ? String.join("\n", out) : text;
  }

  // Pasa la racha a la salida: oculta si tiene 3 o más líneas de código, y
  // conserva las líneas en blanco que quedaron después del código.
  private static boolean flushRun(List<String> run, int codeCount, List<String> out) {
    boolean hide = codeCount >= MIN_CODE_RUN;
    if (hide) {
      int lastCode = run.size() - 1;
      while (run.get(lastCode).isBlank()) {
        lastCode--;
      }
      out.add(HIDDEN_CODE);
      out.addAll(run.subList(lastCode + 1, run.size()));
    } else {
      out.addAll(run);
    }
    run.clear();
    return hide;
  }

  private String normalized(String value) {
    return value.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
  }
}
