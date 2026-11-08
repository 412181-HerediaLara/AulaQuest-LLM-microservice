package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class NegationTest {

  private static TermAnalyzer plain(TermLanguage language) {
    return new TermAnalyzer(language, TermStemmer.IDENTITY);
  }

  static Stream<Arguments> negationsOfEachLanguage() {
    return Stream.of(
        Arguments.of(TermLanguage.ES, "La normalización no elimina la redundancia", "redundancia"),
        Arguments.of(TermLanguage.ES, "Nunca usa trazas", "trazas"),
        Arguments.of(TermLanguage.ES, "Jamás guarda sesiones", "sesiones"),
        Arguments.of(TermLanguage.ES, "No elimina datos ni evita anomalías", "anomalias"),
        Arguments.of(TermLanguage.ES, "Funciona sin estado", "estado"),
        Arguments.of(TermLanguage.ES, "Tampoco usa métricas", "metricas"),
        Arguments.of(TermLanguage.EN, "It does not keep state", "state"),
        Arguments.of(TermLanguage.EN, "It never stores sessions", "sessions"),
        Arguments.of(TermLanguage.EN, "No session is stored", "session"),
        Arguments.of(TermLanguage.EN, "A server without state", "state"),
        Arguments.of(TermLanguage.EN, "It cannot scale horizontally", "scale"),
        Arguments.of(TermLanguage.PT, "O servidor não guarda o estado", "estado"),
        Arguments.of(TermLanguage.PT, "Nunca usa traces", "traces"),
        Arguments.of(TermLanguage.PT, "Funciona sem estado", "estado"),
        Arguments.of(TermLanguage.PT, "Não elimina dados nem evita anomalias", "anomalias"),
        Arguments.of(TermLanguage.PT, "Jamais guarda sessões", "sessoes"));
  }

  @ParameterizedTest
  @MethodSource("negationsOfEachLanguage")
  void aTermAfterANegationOfItsLanguageIsNegated(TermLanguage language, String text, String term) {
    Negation.Polarity polarity = Negation.of(text, plain(language));

    assertThat(polarity.negated()).contains(term);
    assertThat(polarity.affirmed()).doesNotContain(term);
  }

  @ParameterizedTest
  @MethodSource("contractions")
  void anEnglishContractionNegatesLikeNot(String text) {
    assertThat(Negation.of(text, plain(TermLanguage.EN)).negated()).contains("state");
  }

  static Stream<String> contractions() {
    return Stream.of("It doesn't keep state", "It isn't keeping state", "They don't keep state",
        "It can't keep state", "It won't keep state", "It wasn’t keeping state");
  }

  @Test
  void aLoneTThatIsNotAContractionDoesNotNegate() {
    assertThat(Negation.of("The t state is kept", plain(TermLanguage.EN)).affirmed())
        .contains("state");
  }

  @ParameterizedTest
  @MethodSource("falseNegators")
  void aFalseNegatorDoesNotNegate(TermLanguage language, String text, String term) {
    Negation.Polarity polarity = Negation.of(text, plain(language));

    assertThat(polarity.affirmed()).contains(term);
    assertThat(polarity.negated()).doesNotContain(term);
  }

  static Stream<Arguments> falseNegators() {
    return Stream.of(
        Arguments.of(TermLanguage.ES, "No solo registra eventos sino también métricas", "registra"),
        Arguments.of(TermLanguage.ES, "Sin embargo guarda el estado", "guarda"),
        Arguments.of(TermLanguage.EN, "It not only records events", "records"),
        Arguments.of(TermLanguage.EN, "Not just logs", "logs"),
        Arguments.of(TermLanguage.PT, "Não apenas registra eventos", "registra"),
        Arguments.of(TermLanguage.PT, "Não só registra eventos", "registra"));
  }

  @Test
  void theNegationReachesThreeWordsAndNoFurther() {
    Negation.Polarity polarity = Negation.of("No elimina la redundancia de datos",
        plain(TermLanguage.ES));

    assertThat(polarity.negated()).containsExactlyInAnyOrder("elimina", "redundancia");
    assertThat(polarity.affirmed()).containsExactly("datos");
  }

  @Test
  void theNegationStopsAtTheEndOfTheClause() {
    Negation.Polarity polarity = Negation.of("No muestra salidas; usa trazas",
        plain(TermLanguage.ES));

    assertThat(polarity.negated()).containsExactlyInAnyOrder("muestra", "salidas");
    assertThat(polarity.affirmed()).containsExactlyInAnyOrder("usa", "trazas");
  }

  @Test
  void aTermUsedBothWaysIsInBothSetsAndTheNegatorsAreNotTerms() {
    Negation.Polarity polarity = Negation.of(
        Arrays.asList("Nunca guarda estado.", null, "El servidor guarda estado."),
        plain(TermLanguage.ES));

    assertThat(polarity.negated()).containsExactlyInAnyOrder("guarda", "estado");
    assertThat(polarity.affirmed()).containsExactlyInAnyOrder("servidor", "guarda", "estado");
    assertThat(polarity.affirmed()).doesNotContain("nunca");
  }

  @Test
  void theTermsAreTakenToTheirRootAndANullTextHasNone() {
    Negation.Polarity polarity = Negation.of("Requests do not keep tokens",
        new TermAnalyzer(TermLanguage.EN, LightStemmer.INSTANCE));

    assertThat(polarity.negated()).contains("keep", "token");
    assertThat(Negation.of((String) null, plain(TermLanguage.ES))).isEqualTo(Negation.Polarity.NONE);
    assertThat(Negation.of(List.of(), plain(TermLanguage.ES)).affirmed()).isEmpty();
  }
}
