package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Nombre visible del material RAG: la columna es {@code VARCHAR(255)}, así que
 * el nombre se acota antes de persistirlo. El recorte conserva una extensión
 * razonable y nunca parte un par surrogate (un emoji a medias se corrompe al
 * escribir el texto). */
public final class MaterialFileName {
  /** Largo máximo del nombre visible (columna {@code VARCHAR(255)}). */
  private static final int MAX_LENGTH = 255;

  /** Largo mínimo de una extensión conservable al truncar (".7z", ".md"). */
  private static final int MIN_EXTENSION_LENGTH = 2;

  /** Largo máximo de una extensión conservable al truncar (".markdown"). */
  private static final int MAX_EXTENSION_LENGTH = 16;

  private MaterialFileName() { }

  /** @param name nombre propuesto
   * @return el nombre, acotado al largo de la columna */
  public static String truncate(String name) {
    if (name.length() <= MAX_LENGTH) {
      return name;
    }
    String extension = extensionOf(name);
    return prefixAtCodePoint(name, MAX_LENGTH - extension.length()) + extension;
  }

  /** @param name nombre del archivo
   * @return la extensión con su punto ({@code ".pdf"}), o vacío si no hay una
   *     razonable al final del nombre */
  private static String extensionOf(String name) {
    int dot = name.lastIndexOf('.');
    if (dot <= name.lastIndexOf('/') || dot <= name.lastIndexOf('\\')) {
      return "";
    }
    String extension = name.substring(dot);
    if (extension.length() < MIN_EXTENSION_LENGTH || extension.length() > MAX_EXTENSION_LENGTH) {
      return "";
    }
    for (int i = 1; i < extension.length(); i++) {
      if (!Character.isLetterOrDigit(extension.charAt(i))) {
        return "";
      }
    }
    return extension;
  }

  private static String prefixAtCodePoint(String name, int limit) {
    int cut = Math.max(0, Math.min(limit, name.length()));
    if (cut > 0 && Character.isHighSurrogate(name.charAt(cut - 1))) {
      cut--;
    }
    return name.substring(0, cut);
  }
}
