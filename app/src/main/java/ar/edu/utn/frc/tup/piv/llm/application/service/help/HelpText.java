package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Normaliza el texto de la persona: minúsculas, sin tildes ni puntuación.
 */
final class HelpText {

  /** Todo lo que no es letra ni número. */
  private static final Pattern NON_WORD = Pattern.compile("[^a-z0-9]+");

  private HelpText() {
  }

  /**
   * @param text texto original, o null
   * @return palabras en minúsculas y sin tildes separadas por un espacio
   */
  static String normalize(String text) {
    String plain = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    return NON_WORD.matcher(plain).replaceAll(" ").trim();
  }
}
