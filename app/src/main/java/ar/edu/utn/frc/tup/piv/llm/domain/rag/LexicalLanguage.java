package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Locale;

// Registro 2026-11-17 (paso 7 del plan léxico): el índice léxico de cada
// fragmento se arma con la configuración de texto de su idioma. Solo los tres
// idiomas que distingue el corrector; cualquier otro, o ninguno, es español,
// como hasta ahora.
/** Idioma del índice léxico de un fragmento. */
public enum LexicalLanguage {

  /** Español: la configuración de siempre. */
  ES("es"),

  /** Inglés. */
  EN("en"),

  /** Portugués. */
  PT("pt");

  /** Código ISO 639-1 que se guarda en {@code rag_chunks.lexical_language}. */
  private final String isoCode;

  LexicalLanguage(String codeParam) {
    this.isoCode = codeParam;
  }

  /** @return el código ISO 639-1 del idioma */
  public String code() {
    return isoCode;
  }

  /** @param iso código ISO 639-1 declarado, posiblemente null
   * @return su idioma; español si falta o no es uno de los tres */
  public static LexicalLanguage fromIso(String iso) {
    if (iso == null) {
      return ES;
    }
    String normalized = iso.strip().toLowerCase(Locale.ROOT);
    for (LexicalLanguage language : values()) {
      if (language.isoCode.equals(normalized)) {
        return language;
      }
    }
    return ES;
  }
}
