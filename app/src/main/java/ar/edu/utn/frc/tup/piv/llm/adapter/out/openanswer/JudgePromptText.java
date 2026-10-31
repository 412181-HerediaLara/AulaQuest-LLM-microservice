package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Textos del mensaje del usuario del corrector, compartidos por el prompt de un
 * solo texto (v1) y el de criterios (v2): cada texto se acota y se neutraliza
 * para que nadie pueda abrir ni cerrar las etiquetas propias del prompt.
 */
final class JudgePromptText {

  /** Etiqueta de cada referencia. */
  static final String REFERENCE_TAG = "referencia";

  /** Etiqueta de cada criterio. */
  static final String CRITERION_TAG = "criterio";

  /** Largo máximo de cada texto enviado al modelo. */
  private static final int MAX_TEXT_CHARS = 4000;

  /** Neutraliza las etiquetas de referencia y de criterio; las demás las
   * cubre {@link UntrustedText}. */
  private static final Pattern OWN_TAGS = Pattern.compile(
      "<(\\s*/?\\s*(?:" + REFERENCE_TAG + "|" + CRITERION_TAG + ")\\b)", Pattern.CASE_INSENSITIVE);

  private JudgePromptText() { }

  /** Mensaje del prompt v1: enunciado, rúbrica, material y respuesta.
   * @param statement enunciado, o null
   * @param rubric rúbrica del docente o la predefinida
   * @param references material de referencia
   * @param studentAnswer respuesta del alumno; es dato
   * @return el mensaje del usuario */
  static String textUserPrompt(String statement, String rubric, List<String> references, String studentAnswer) {
    StringBuilder prompt = new StringBuilder(statementPart(statement));
    prompt.append(tagged(UntrustedText.RUBRIC_TAG, rubric)).append('\n');
    return prompt.append(referencesAndAnswer(references, studentAnswer)).toString();
  }

  /** @param statement enunciado, o null o en blanco
   * @return el enunciado etiquetado con su salto, o vacío */
  static String statementPart(String statement) {
    return statement == null || statement.isBlank() ? "" : tagged(UntrustedText.STATEMENT_TAG, statement) + "\n";
  }

  /** @param references material de referencia
   * @param studentAnswer respuesta del alumno; es dato
   * @return cada referencia etiquetada y, al final, la respuesta delimitada */
  static String referencesAndAnswer(List<String> references, String studentAnswer) {
    StringBuilder text = new StringBuilder();
    for (String reference : references) {
      text.append(tagged(REFERENCE_TAG, reference)).append('\n');
    }
    return text.append(UntrustedText.studentMessage(safe(studentAnswer))).toString();
  }

  /** @param tag etiqueta
   * @param text texto a envolver
   * @return el texto neutralizado dentro de la etiqueta */
  static String tagged(String tag, String text) {
    return "<" + tag + ">" + safe(text) + "</" + tag + ">";
  }

  /** @param text texto recibido
   * @return el texto acotado, sin etiquetas propias del prompt */
  static String safe(String text) {
    return OWN_TAGS.matcher(UntrustedText.neutralize(limited(text))).replaceAll("‹$1");
  }

  private static String limited(String text) {
    if (text == null) {
      return "";
    }
    return text.codePointCount(0, text.length()) <= MAX_TEXT_CHARS
        ? text : text.substring(0, text.offsetByCodePoints(0, MAX_TEXT_CHARS));
  }
}
