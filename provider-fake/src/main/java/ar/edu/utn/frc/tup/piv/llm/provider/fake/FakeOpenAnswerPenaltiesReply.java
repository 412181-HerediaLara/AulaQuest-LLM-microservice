package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Penalizaciones en la respuesta fake del corrector de preguntas abiertas
 * (registro 2026-11-12): por cada penalización que trae el prompt, una entrada
 * cumplida (sin descuento), en el formato que lee {@code PenaltyJudgePrompt}.
 */
final class FakeOpenAnswerPenaltiesReply {

  /** Etiqueta de cada penalización en el mensaje del usuario, con su clave. */
  private static final Pattern PENALTY = Pattern.compile("<penalizacion clave=\"([\\p{Ll}\\p{Nd}_]{1,40})\">");

  private FakeOpenAnswerPenaltiesReply() { }

  /** @param reply respuesta fake del corrector, un objeto JSON
   * @param prompt prompt completo de la invocación
   * @return la respuesta con {@code penalties}, o igual si no hay */
  static String withPenalties(String reply, String prompt) {
    String penalties = PENALTY.matcher(prompt).results()
        .map(match -> "{\"key\": \"" + match.group(1)
            + "\", \"breach\": 0.0, \"justification\": \"Justificación fake de la penalización.\"}")
        .collect(Collectors.joining(", "));
    if (penalties.isEmpty()) {
      return reply;
    }
    int end = reply.lastIndexOf('}');
    return reply.substring(0, end) + ", \"penalties\": [" + penalties + "]}";
  }
}
