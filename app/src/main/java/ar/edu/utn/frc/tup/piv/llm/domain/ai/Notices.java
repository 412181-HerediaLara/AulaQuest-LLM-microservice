package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Locale;

/** Elige el aviso fijo del tutor según el idioma de la interacción. */
public final class Notices {
  private Notices() { }

  /** @param language "es", "en" o "pt"; otro valor o null, español
   * @param spanish aviso en español
   * @param english aviso en inglés
   * @param portuguese aviso en portugués
   * @return el aviso en ese idioma */
  public static String pick(String language, String spanish, String english, String portuguese) {
    String code = language == null ? "" : language.toLowerCase(Locale.ROOT);
    return switch (code) {
      case "en" -> english;
      case "pt" -> portuguese;
      default -> spanish;
    };
  }
}
