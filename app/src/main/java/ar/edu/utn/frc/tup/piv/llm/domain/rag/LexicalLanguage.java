package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Locale;

// Registro 2026-11-17 (paso 7 del plan léxico): el índice léxico de cada
// fragmento se arma con la configuración de texto de su idioma. Solo los tres
// idiomas que distingue el corrector; cualquier otro, o ninguno, es español,
// como hasta ahora.
/** Idioma del índice léxico de un fragmento. */
public enum LexicalLanguage {

  /** Español: la configuración de siempre. */
  ES("es", "spanish"),

  /** Inglés. */
  EN("en", "english"),

  /** Portugués. */
  PT("pt", "portuguese");

  /** Código ISO 639-1 que se guarda en {@code rag_chunks.lexical_language}. */
  private final String isoCode;

  /** Configuración de texto de PostgreSQL ({@code regconfig}) del idioma. */
  private final String regconfig;

  LexicalLanguage(String codeParam, String textSearchConfigParam) {
    this.isoCode = codeParam;
    this.regconfig = textSearchConfigParam;
  }

  /** @return el código ISO 639-1 del idioma */
  public String code() {
    return isoCode;
  }

  // La migración V286 escribe el mismo mapeo en el CASE de content_tsv;
  // LexicalIndexByLanguageCorpusIT compara los dos.
  /** @return la configuración de texto de PostgreSQL del idioma */
  public String textSearchConfig() {
    return regconfig;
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
