package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Respuesta fake del corrector de preguntas abiertas por criterios (registro
 * 2026-10-31): un puntaje completo por cada criterio que trae el prompt, en
 * el formato que lee {@code CriteriaJudgePrompt}.
 */
final class FakeOpenAnswerCriteriaReply {

  /** Comienzo del prompt base por criterios. */
  static final String MARKER = "Sos un corrector de preguntas abiertas por criterios";

  /** Etiqueta de cada criterio en el mensaje del usuario, con su clave. */
  private static final Pattern CRITERION = Pattern.compile("<criterio clave=\"([\\p{Ll}\\p{Nd}_]{1,40})\">");

  private FakeOpenAnswerCriteriaReply() { }

  /** @param prompt prompt completo de la invocación
   * @return la evaluación fake, con cada criterio en 1 */
  static String create(String prompt) {
    String scores = CRITERION.matcher(prompt).results()
        .map(match -> "{\"key\": \"" + match.group(1)
            + "\", \"score\": 1.0, \"justification\": \"Justificación fake del criterio.\"}")
        .collect(Collectors.joining(", "));
    return "{\"criteria\": [" + scores + "], \"justification\": \"Justificación fake por criterios.\"}";
  }
}
