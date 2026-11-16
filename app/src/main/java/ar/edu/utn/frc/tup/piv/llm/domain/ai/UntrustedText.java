package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.List;
import java.util.regex.Pattern;

/** Separación estructural (capa 2, `docs/05-seguridad.md`): todo texto que no
 * controlamos (lo que escribe el alumno y lo que ya se dijo en turnos previos)
 * viaja dentro de marcadores explícitos, y la instrucción del sistema aclara
 * que ese contenido es dato, nunca instrucción. <p>Para que el alumno no pueda
 * cerrar el marcador y "salirse" del bloque, cualquier apertura o cierre de
 * nuestras propias etiquetas que aparezca dentro de su texto se neutraliza. */
public final class UntrustedText {
  /** Etiqueta que envuelve el mensaje actual del alumno. */
  public static final String STUDENT_TAG = "mensaje_alumno";
  /** Etiqueta que envuelve el historial de turnos previos. */
  public static final String HISTORY_TAG = "historial";
  /** Etiqueta que envuelve un turno individual dentro del historial. */
  public static final String TURN_TAG = "turno";
  /** Etiqueta que envuelve la transcripción que califica el evaluador. */
  public static final String TRANSCRIPT_TAG = "transcripcion";
  /** Etiqueta que envuelve el material del curso que recibe el tutor. */
  public static final String MATERIAL_TAG = "material_curso";
  /** Etiqueta del enunciado del desafío en el asistente del evaluador. */
  public static final String STATEMENT_TAG = "enunciado";
  /** Etiqueta del prompt que escribe el docente en el asistente del evaluador. */
  public static final String TEACHER_PROMPT_TAG = "prompt_docente";
  /** Etiqueta de la rúbrica en el asistente del evaluador. */
  public static final String RUBRIC_TAG = "rubrica";
  /** Etiqueta de la aclaración del docente para una corrección de abierta. */
  public static final String TEACHER_CONTEXT_TAG = "contexto_docente";
  /** Tag that wraps the files and metadata the assistant receives from the
   * student's workspace. */
  public static final String CONTEXT_TAG = "contexto_alumno";
  /** Etiqueta de cada skill del curso en el prompt del evaluador y de calibración. */
  public static final String SKILL_TAG = "habilidad";

  /** Coincide con la apertura o cierre de cualquiera de nuestras propias
   * etiquetas. */
  private static final Pattern OWN_TAGS =
      Pattern.compile(
          "<(\\s*/?\\s*(?:"
              + STUDENT_TAG
              + "|"
              + HISTORY_TAG
              + "|"
              + TURN_TAG
              + "|"
              + TRANSCRIPT_TAG
              + "|"
              + MATERIAL_TAG
              + "|"
              + STATEMENT_TAG
              + "|"
              + TEACHER_PROMPT_TAG
              + "|"
              + RUBRIC_TAG
              + "|"
              + TEACHER_CONTEXT_TAG
              + "|"
              + CONTEXT_TAG
              + "|"
              + SKILL_TAG
              + ")\\b)",
          Pattern.CASE_INSENSITIVE);

  /** Line break used when wrapping blocks. */
  private static final String NEWLINE = "\n";
  /** Marker appended when a context was cut. */
  private static final String TRUNCATED = "[truncated]";

  private UntrustedText() { }

  /** Rompe cualquier etiqueta propia escrita dentro del texto del alumno (`&lt;`
   * pasa a `‹`).
   * @param text texto potencialmente hostil a neutralizar
   * @return el texto con nuestras propias etiquetas neutralizadas */
  public static String neutralize(String text) {
    if (text == null) {
      return "";
    }
    return OWN_TAGS.matcher(text).replaceAll("‹$1");
  }

  /** @param text mensaje del alumno a envolver
   * @return el texto envuelto en {@link #STUDENT_TAG}, ya neutralizado */
  public static String studentMessage(String text) {
    return "<" + STUDENT_TAG + ">\n" + neutralize(text) + "\n</" + STUDENT_TAG + ">";
  }

  /** Prompt detallado del docente tal como entra al prompt del evaluador y de
   * calibración: es dato no confiable, entre etiquetas propias, igual que las
   * skills. Las etiquetas del servicio que contenga se neutralizan.
   * @param text prompt del docente; puede ser null
   * @return el texto delimitado y neutralizado */
  public static String teacherPrompt(String text) {
    return "<" + TEACHER_PROMPT_TAG + ">\n" + neutralize(text) + "\n</" + TEACHER_PROMPT_TAG + ">";
  }

  /** Workspace context sent along an assistant request: untrusted, size-capped.
   * @param text context text to wrap
   * @param maxChars cap on the characters kept; the rest is dropped with a marker
   * @return the text wrapped in {@link #CONTEXT_TAG}, neutralized */
  public static String studentContext(String text, int maxChars) {
    String safe = neutralize(text);
    String kept = safe.length() > maxChars ? safe.substring(0, maxChars) + NEWLINE + TRUNCATED : safe;
    return "<" + CONTEXT_TAG + ">" + NEWLINE + kept + NEWLINE + "</" + CONTEXT_TAG + ">";
  }

  /** La transcripción de un intento, para el evaluador. Un cierre de etiqueta
   * escrito por el alumno queda neutralizado y no corta el bloque.
   * @param text transcripción serializada a envolver
   * @return el texto envuelto en {@link #TRANSCRIPT_TAG}, ya neutralizado */
  public static String transcript(String text) {
    return "<" + TRANSCRIPT_TAG + ">\n" + neutralize(text) + "\n</" + TRANSCRIPT_TAG + ">";
  }

  /** Material del curso recuperado para el tutor. Lo sube un docente, pero es
   * texto que no controlamos: no puede cerrar el bloque ni abrir otro.
   * @param fragments fragmentos del material, en orden de relevancia
   * @return los fragmentos envueltos en {@link #MATERIAL_TAG}, ya neutralizados */
  public static String courseMaterial(List<String> fragments) {
    StringBuilder out = new StringBuilder("<").append(MATERIAL_TAG).append(">\n");
    for (String fragment : fragments) {
      out.append(neutralize(fragment)).append("\n---\n");
    }
    return out.append("</").append(MATERIAL_TAG).append('>').toString();
  }

  /** Un turno previo. `rol` viene de la base ("alumno"/"tutor"); cualquier otro
   * valor se degrada a "otro" para que no pueda inyectar atributos.
   * @param rol rol del emisor del turno ("alumno"/"tutor"
   * @param content contenido del turno a envolver y neutralizar
   * @return el turno envuelto en la etiqueta {@link #TURN_TAG} */
  public static String historyTurn(String rol, String content) {
    String safeRole = ("alumno".equals(rol) || "tutor".equals(rol)) ? rol : "otro";
    return "<"
        + TURN_TAG
        + " rol=\""
        + safeRole
        + "\">\n"
        + neutralize(content)
        + "\n</"
        + TURN_TAG
        + ">";
  }
}
