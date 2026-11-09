package ar.edu.utn.frc.tup.piv.llm.application.service.help;

/**
 * Corta una respuesta larga en un límite de párrafo, línea u oración.
 */
final class HelpPager {

  /** Fracción mínima del tope que debe ocupar la primera parte. */
  private static final int MIN_FRACTION = 3;

  // Parte mostrada y resto pendiente (vacío si entró completa).
  record Page(String shown, String rest) {
  }

  private HelpPager() {
  }

  /**
   * @param text respuesta completa
   * @param max tope de caracteres de la parte mostrada
   * @return la parte a mostrar y el resto
   */
  static Page split(String text, int max) {
    if (text.length() <= max) {
      return new Page(text, "");
    }
    int floor = max / MIN_FRACTION;
    int cut = lastBreak(text, max, floor);
    return new Page(text.substring(0, cut).strip(), text.substring(cut).strip());
  }

  private static int lastBreak(String text, int max, int floor) {
    for (String mark : new String[] {"\n\n", "\n", ". ", " "}) {
      int at = text.lastIndexOf(mark, max);
      if (at >= floor) {
        return at + (". ".equals(mark) ? 1 : 0);
      }
    }
    return max;
  }
}
