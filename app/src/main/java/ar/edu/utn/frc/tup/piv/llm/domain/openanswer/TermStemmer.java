package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

// Punto de enganche del stemmer del corrector sin IA (registro 2026-11-07):
// lleva una palabra a su raíz según el idioma, para que "normalizar" y
// "normalización" cuenten como el mismo término. Por ahora solo existe la
// identidad; un stemmer real se mide antes con el acervo léxico.
/** Lleva una palabra normalizada a su raíz en un idioma. */
@FunctionalInterface
public interface TermStemmer {

  /** Sin stemming: cada palabra es su propia raíz. */
  TermStemmer IDENTITY = (word, language) -> word;

  /** @param word palabra normalizada, de contenido
   * @param language idioma del texto de donde sale
   * @return su raíz; nunca vacía */
  String stem(String word, TermLanguage language);
}
