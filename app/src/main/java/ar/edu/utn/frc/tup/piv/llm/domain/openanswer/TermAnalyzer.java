package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.List;
import java.util.Objects;

// Cómo el corrector sin IA saca los términos de un texto: las palabras de
// AnswerTerms, sin las vacías del idioma y llevadas a su raíz. SPANISH es lo
// de siempre: español y sin stemming, igual que AnswerTerms.contentWords.
/** @param language idioma del texto
 * @param stemmer cómo se lleva cada palabra a su raíz */
public record TermAnalyzer(TermLanguage language, TermStemmer stemmer) {

  /** Español sin stemming: el comportamiento anterior al registro 2026-11-07. */
  public static final TermAnalyzer SPANISH = new TermAnalyzer(TermLanguage.ES, TermStemmer.IDENTITY);

  /** Exige idioma y stemmer. */
  public TermAnalyzer {
    Objects.requireNonNull(language, "language");
    Objects.requireNonNull(stemmer, "stemmer");
  }

  /** @param text texto original, posiblemente null
   * @return sus términos de contenido, en orden y con repeticiones */
  public List<String> contentWords(String text) {
    return AnswerTerms.words(text).stream()
        .filter(word -> word.length() >= AnswerTerms.MIN_TERM_LENGTH && !language.isStopword(word))
        .map(word -> stemmer.stem(word, language))
        .toList();
  }

  /** @param word palabra normalizada
   * @return si es una palabra vacía del idioma */
  public boolean isStopword(String word) {
    return language.isStopword(word);
  }
}
