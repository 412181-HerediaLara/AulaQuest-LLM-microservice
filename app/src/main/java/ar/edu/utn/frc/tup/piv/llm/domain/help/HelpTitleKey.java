package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.text.Normalizer;
import java.util.Locale;

/** Clave estable de una guía: título sin tildes ni puntuación, salvo + y #. */
public final class HelpTitleKey {

  private HelpTitleKey() {
  }

  /**
   * @param title título de la guía
   * @return clave normalizada; vacía si no hay letras ni dígitos
   */
  public static String of(String title) {
    if (title == null) {
      return "";
    }
    return Normalizer.normalize(title, Normalizer.Form.NFD)
        .replaceAll("\\p{M}", "")
        .toLowerCase(Locale.ROOT)
        .replaceAll("[^\\p{L}\\p{N}\\s+#]", " ")
        .replaceAll("\\s+", " ")
        .trim();
  }
}
