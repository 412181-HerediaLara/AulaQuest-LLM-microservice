package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

/** Acota la respuesta del agente aunque el modelo no respete el prompt:
 * corta en el último fin de oración que entra y, si no hay ninguno, en la
 * última palabra con puntos suspensivos. */
final class AgentAnswerLength {
  /** Fines de oración en los que se puede cortar. */
  private static final String SENTENCE_ENDS = ".!?";
  /** Marca de un corte que no cae en un fin de oración. */
  private static final String ELLIPSIS = "…";

  private AgentAnswerLength() { }

  /** @param answer respuesta del modelo, ya sin auto-menciones
   * @param maxChars largo máximo
   * @return la respuesta si entra; si no, cortada sin partir una palabra */
  static String shorten(String answer, int maxChars) {
    if (answer == null) {
      return "";
    }
    String text = answer.strip();
    if (text.length() <= maxChars) {
      return text;
    }
    String head = text.substring(0, maxChars);
    int sentenceEnd = -1;
    for (int i = head.length() - 1; i >= 0 && sentenceEnd < 0; i--) {
      if (SENTENCE_ENDS.indexOf(head.charAt(i)) >= 0
          && (i + 1 == text.length() || Character.isWhitespace(text.charAt(i + 1)))) {
        sentenceEnd = i;
      }
    }
    if (sentenceEnd > 0) {
      return head.substring(0, sentenceEnd + 1);
    }
    int lastSpace = head.substring(0, maxChars - ELLIPSIS.length()).lastIndexOf(' ');
    String cut = lastSpace > 0 ? head.substring(0, lastSpace) : head.substring(0, maxChars - ELLIPSIS.length());
    return cut.stripTrailing() + ELLIPSIS;
  }
}
