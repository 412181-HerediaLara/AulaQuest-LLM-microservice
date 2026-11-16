package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Foco de un turno: el único elemento que el parche puede tocar. Formas admitidas (contrato-copiloto-v1.md):
 * {@code dimensions[<key>].name|weight|description}, {@code golden_cases[<n>]} y {@code teacher_prompt}.
 * @param kind tipo de elemento
 * @param key clave de la dimensión (solo {@link Kind#DIMENSION_FIELD})
 * @param field campo de la dimensión (solo {@link Kind#DIMENSION_FIELD})
 * @param caseIndex índice del caso, desde 0 (solo {@link Kind#CASE})
 */
public record CopilotFocus(Kind kind, String key, String field, int caseIndex) {

  /** Tipo de elemento enfocado. */
  public enum Kind {
    /** Un campo de una dimensión. */
    DIMENSION_FIELD,
    /** Un caso completo de golden_cases. */
    CASE,
    /** Las instrucciones del docente. */
    TEACHER_PROMPT
  }

  private static final Pattern DIMENSION = Pattern.compile(
      "dimensions\\[([a-z0-9_]{2,40})\\]\\.(name|weight|description)");
  private static final Pattern CASE = Pattern.compile("golden_cases\\[(0|[1-9]\\d{0,3})\\]");
  private static final String PROMPT = "teacher_prompt";

  /** Valida la forma de cada tipo de foco. */
  public CopilotFocus {
    if (kind == null) {
      throw new IllegalArgumentException("focus kind is required");
    }
  }

  /** Lee la ruta de foco que manda el front.
   * @param path ruta, por ejemplo {@code dimensions[claridad].description}
   * @return el foco
   * @throws IllegalArgumentException si la ruta no tiene una de las formas admitidas */
  public static CopilotFocus parse(String path) {
    if (path == null) {
      throw new IllegalArgumentException("focus is required");
    }
    Matcher dimension = DIMENSION.matcher(path);
    if (dimension.matches()) {
      return new CopilotFocus(Kind.DIMENSION_FIELD, dimension.group(1), dimension.group(2), -1);
    }
    Matcher caseMatcher = CASE.matcher(path);
    if (caseMatcher.matches()) {
      return new CopilotFocus(Kind.CASE, null, null, Integer.parseInt(caseMatcher.group(1)));
    }
    if (PROMPT.equals(path)) {
      return new CopilotFocus(Kind.TEACHER_PROMPT, null, null, -1);
    }
    throw new IllegalArgumentException("focus mal formado");
  }
}
