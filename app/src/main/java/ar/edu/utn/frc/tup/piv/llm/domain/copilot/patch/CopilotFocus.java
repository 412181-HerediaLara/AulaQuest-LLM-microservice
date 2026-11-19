package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Foco de un turno: el único elemento que el parche puede tocar. Formas
// admitidas: dimensions[key].name|weight|description,
// dimensions[key].levels.low|medium|high, golden_cases[n] y teacher_prompt.
/**
 * @param kind tipo de elemento
 * @param key clave de la dimensión (solo DIMENSION_FIELD)
 * @param field campo de la dimensión (solo DIMENSION_FIELD)
 * @param caseIndex índice del caso, desde 0 (solo CASE)
 */
public record CopilotFocus(Kind kind, String key, String field, int caseIndex) {

  /** Tipo de elemento enfocado. */
  public enum Kind {
    /** Un campo de una dimensión. */
    DIMENSION_FIELD,
    /** Un caso completo de golden_cases. */
    CASE,
    /** Las instrucciones del docente. */
    TEACHER_PROMPT,
    /** Propuesta pendiente que se pide rehacer. */
    PROPOSAL
  }

  /** Forma de un foco sobre un campo de dimensión. */
  private static final Pattern DIMENSION = Pattern.compile(
      "dimensions\\[([a-z0-9_]{2,40})\\]\\.(name|weight|description|levels\\.(?:low|medium|high))");
  /** Forma de un foco sobre un caso. */
  private static final Pattern CASE = Pattern.compile("golden_cases\\[(0|[1-9]\\d{0,3})\\]");
  /** Clave del foco sobre las instrucciones del docente. */
  private static final String PROMPT = "teacher_prompt";

  /** Valida la forma de cada tipo de foco. */
  public CopilotFocus {
    if (kind == null) {
      throw new IllegalArgumentException("focus kind is required");
    }
  }

  /**
   * Lee la ruta de foco que manda el front.
   * @param path ruta, por ejemplo {@code dimensions[claridad].description}
   * @return el foco
   * @throws IllegalArgumentException si la ruta no tiene una de las formas
   * admitidas
   */
  public static CopilotFocus parse(String path) {
    if (path == null) {
      throw new IllegalArgumentException("focus is required");
    }
    if (path.startsWith("proposal:")) {
      try {
        String id = path.substring("proposal:".length());
        if (!java.util.UUID.fromString(id).toString().equals(id)) {
          throw new IllegalArgumentException("UUID inválido");
        }
        return new CopilotFocus(Kind.PROPOSAL, id, null, -1);
      } catch (IllegalArgumentException invalid) {
        throw new IllegalArgumentException("focus mal formado", invalid);
      }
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
