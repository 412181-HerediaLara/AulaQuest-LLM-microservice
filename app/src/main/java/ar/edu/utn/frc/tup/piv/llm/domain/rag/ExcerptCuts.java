package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Cortes del extracto en límite de oración o de palabra (SDD 09, AC-3). */
final class ExcerptCuts {

  /** Caracteres de prosa que se consideran significativos antes de un corte. */
  private static final int MIN_PROSE_CHARS = 40;

  private ExcerptCuts() { }

  /** @param text texto a cortar
   * @param maxChars tope
   * @return el texto cortado en la última oración completa, o en palabra */
  static String cutSentence(String text, int maxChars) {
    if (text.length() <= maxChars) {
      return text.strip();
    }
    String window = text.substring(0, maxChars);
    int boundary = Math.max(window.lastIndexOf(". "), Math.max(window.lastIndexOf("? "),
        Math.max(window.lastIndexOf("! "), window.lastIndexOf(": "))));
    if (boundary >= MIN_PROSE_CHARS) {
      return window.substring(0, boundary + 1).strip();
    }
    return cutWords(text, maxChars);
  }

  /** @param text texto a cortar
   * @param maxChars tope
   * @return el texto cortado en límite de palabra */
  static String cutWords(String text, int maxChars) {
    if (text.length() <= maxChars) {
      return text.strip();
    }
    String window = text.substring(0, maxChars);
    int space = window.lastIndexOf(' ');
    return space > 0 ? window.substring(0, space).strip() : window.strip();
  }
}
