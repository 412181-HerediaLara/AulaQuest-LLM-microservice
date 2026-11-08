package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.List;
import org.junit.jupiter.api.Test;

class TermAnalyzerTest {

  private static final CoverageTolerance TOLERANCE = new CoverageTolerance(0.7, 0.3, 2);

  private static final TermAnalyzer ENGLISH = new TermAnalyzer(TermLanguage.EN, TermStemmer.IDENTITY);

  // SPANISH es lo de antes: mismas palabras que AnswerTerms.contentWords.
  @Test
  void spanishGivesTheSameContentWordsAsBefore() {
    String text = "La pila es una estructura LIFO: el último que entra es el primero que sale.";

    assertThat(TermAnalyzer.SPANISH.contentWords(text)).isEqualTo(AnswerTerms.contentWords(text));
  }

  @Test
  void eachLanguageDropsItsOwnStopwords() {
    assertThat(ENGLISH.contentWords("The index avoids a scan of the whole table."))
        .containsExactly("index", "avoids", "scan", "whole", "table");
    assertThat(TermAnalyzer.SPANISH.contentWords("The index avoids a scan of the whole table."))
        .contains("the", "whole");
  }

  // El enganche del stemmer: cada término sale ya llevado a su raíz.
  @Test
  void theStemmerIsAppliedToEveryTerm() {
    TermAnalyzer truncating = new TermAnalyzer(TermLanguage.ES, (word, language) -> word.substring(0, 4));

    assertThat(truncating.contentWords("normalizar normalización")).containsExactly("norm", "norm");
  }

  @Test
  void theLanguageAndTheStemmerAreRequired() {
    assertThatNullPointerException().isThrownBy(() -> new TermAnalyzer(null, TermStemmer.IDENTITY));
    assertThatNullPointerException().isThrownBy(() -> new TermAnalyzer(TermLanguage.EN, null));
  }

  // Con SPANISH, KeyTerms y CoverageCorrector dan lo mismo que sus firmas anteriores.
  @Test
  void spanishKeepsKeyTermsAndCoverageAsBefore() {
    List<String> fragments = List.of("Una pila apila y desapila elementos en orden LIFO.");
    KeyTermsRules rules = new KeyTermsRules(10, 0, true, true);
    String answer = "Es una estructura LIFO donde se apila y desapila.";

    List<String> before = KeyTerms.of(fragments, "Una pila es LIFO: apilar y desapilar.", "¿Qué es una pila?",
        rules);
    List<String> now = KeyTerms.of(fragments, "Una pila es LIFO: apilar y desapilar.", "¿Qué es una pila?",
        rules, TermAnalyzer.SPANISH);

    assertThat(now).isEqualTo(before);
    assertThat(CoverageCorrector.correct(answer, now, TOLERANCE, TermAnalyzer.SPANISH))
        .isEqualTo(CoverageCorrector.correct(answer, before, TOLERANCE));
  }

  // En inglés, "the" ya no es un término clave ni una palabra que la respuesta "cubre".
  @Test
  void inEnglishFunctionWordsAreNotKeyTerms() {
    List<String> terms = KeyTerms.of(List.of(), "The index avoids a full scan of the table.", "Why an index?",
        new KeyTermsRules(10, 0, true, true), ENGLISH);

    assertThat(terms).containsExactly("avoids", "full", "scan", "table");
  }

  // Una oración en inglés tiene palabras de enlace de su idioma: no es una lista de términos.
  @Test
  void anEnglishSentenceIsNotAWordList() {
    List<String> terms = List.of("avoids", "full", "scan", "table");
    String answer = "It avoids a full scan of the table.";

    assertThat(CoverageCorrector.correct(answer, terms, TOLERANCE, ENGLISH).reason())
        .isEqualTo(ReviewReason.FULL_COVERAGE);
    assertThat(CoverageCorrector.correct("avoids full scan table", terms, TOLERANCE, ENGLISH).reason())
        .isEqualTo(ReviewReason.PARTIAL_COVERAGE);
  }

  // Se compara por raíz, pero el docente ve la primera palabra del material que la produjo.
  @Test
  void theTeacherSeesWordsAndNotStems() {
    TermAnalyzer analyzer = new TermAnalyzer(TermLanguage.ES, LightStemmer.INSTANCE);
    var forms = analyzer.surfaceForms(List.of("Las operaciones basicas", "la operacion basica"));
    List<String> terms = KeyTerms.of(List.of("Las operaciones basicas"), null, null,
        new KeyTermsRules(10, 0, false, false), analyzer);

    CorrectionVerdict verdict = CoverageCorrector.correct(
        "Explica la operacion de una pila", terms, TOLERANCE, analyzer).withTermsAs(forms);

    assertThat(forms)
        .containsEntry(LightStemmer.INSTANCE.stem("basica", TermLanguage.ES), "basicas")
        .containsEntry(LightStemmer.INSTANCE.stem("operacion", TermLanguage.ES), "operaciones");
    assertThat(verdict.matchedTerms()).containsExactly("operaciones");
    assertThat(verdict.missingTerms()).containsExactly("basicas");
    assertThat(TermAnalyzer.SPANISH.surfaceForms(List.of("las pilas")))
        .containsExactly(java.util.Map.entry("pilas", "pilas"));
  }

  // Un término que no salió de esos textos se muestra tal cual.
  @Test
  void aTermWithoutAWordIsShownAsItIs() {
    CorrectionVerdict verdict = new CorrectionVerdict(
        true, true, ReviewReason.FULL_COVERAGE, 1.0, List.of("pil"), List.of());

    assertThat(verdict.withTermsAs(java.util.Map.of()).matchedTerms()).containsExactly("pil");
  }
}
