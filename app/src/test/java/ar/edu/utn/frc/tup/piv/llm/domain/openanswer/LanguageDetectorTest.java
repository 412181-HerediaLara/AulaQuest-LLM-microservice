package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class LanguageDetectorTest {

  @Test
  void eachLanguageIsRecognizedByItsStopwords() {
    assertThat(LanguageDetector.detect("La base de datos guarda los registros en una tabla."))
        .contains(TermLanguage.ES);
    assertThat(LanguageDetector.detect("The database keeps the records in a table with an index."))
        .contains(TermLanguage.EN);
    assertThat(LanguageDetector.detect("O banco de dados guarda os registros em uma tabela."))
        .contains(TermLanguage.PT);
  }

  // Sin dos palabras vacías, o con empate, el texto no dice su idioma.
  @Test
  void aShortTextAListOfTermsOrATieGiveNoLanguage() {
    assertThat(LanguageDetector.detect(null)).isEmpty();
    assertThat(LanguageDetector.detect("indice tabla consulta")).isEmpty();
    assertThat(LanguageDetector.detect("Una clase")).isEmpty();
    assertThat(LanguageDetector.detect("que de")).isEmpty();
  }

  @Test
  void theQuestionReadsAllItsTextsAndFallsBackToSpanish() {
    assertThat(LanguageDetector.forQuestion("Why?", "Because the index avoids a full scan of the table.",
        List.of())).isEqualTo(TermLanguage.EN);
    assertThat(LanguageDetector.forQuestion(null, null, List.of("indices", "tablas")))
        .isEqualTo(TermLanguage.ES);
  }

  @Test
  void anAnswerWithoutSignalTakesTheLanguageOfTheQuestion() {
    assertThat(LanguageDetector.forAnswer("index scan table", TermLanguage.EN)).isEqualTo(TermLanguage.EN);
    assertThat(LanguageDetector.forAnswer("It avoids a scan of the whole table.", TermLanguage.ES))
        .isEqualTo(TermLanguage.EN);
  }

  @Test
  void spanishUsesTheStopwordsOfAnswerTerms() {
    for (String word : List.of("el", "que", "de", "porque", "tambien")) {
      assertThat(TermLanguage.ES.isStopword(word)).isEqualTo(AnswerTerms.isStopword(word));
    }
    assertThat(TermLanguage.ES.isStopword("the")).isFalse();
    assertThat(TermLanguage.EN.isStopword("the")).isTrue();
    assertThat(TermLanguage.PT.isStopword("nao")).isTrue();
  }
}
