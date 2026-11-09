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

  // Revisión del PR #447: con una ventana de 3 palabras "servidor" quedaba afirmado.
  @Test
  void theNegationReachesTheEndOfTheClause() {
    Negation.Polarity polarity = Negation.of("La sesión, no, se guarda en el servidor",
        plain(TermLanguage.ES));

    assertThat(polarity.negated()).containsExactlyInAnyOrder("guarda", "servidor");
    assertThat(polarity.affirmed()).containsExactly("sesion");
  }

  static Stream<Arguments> connectors() {
    return Stream.of(
        Arguments.of(TermLanguage.ES, "No guarda estado y usa un token", "estado"),
        Arguments.of(TermLanguage.ES, "No guarda estado, pero usa un token", "estado"),
        Arguments.of(TermLanguage.ES, "No guarda estado sino un token", "estado"),
        Arguments.of(TermLanguage.EN, "It does not keep state and uses a token", "state"),
        Arguments.of(TermLanguage.EN, "It does not keep state but a token", "state"),
        Arguments.of(TermLanguage.PT, "Não guarda estado mas usa um token", "estado"));
  }

  // Un conector abre otra cláusula: lo que sigue ya no está negado.
  @ParameterizedTest
  @MethodSource("connectors")
  void aConnectorEndsTheNegation(TermLanguage language, String text, String negatedTerm) {
    Negation.Polarity polarity = Negation.of(text, plain(language));

    assertThat(polarity.negated()).contains(negatedTerm).doesNotContain("token");
    assertThat(polarity.affirmed()).contains("token");
  }

  static Stream<Arguments> negationsThatCloseTheClause() {
    return Stream.of(
        Arguments.of(TermLanguage.ES, "La sesión se guarda en el servidor jamás", "servidor"),
        Arguments.of(TermLanguage.ES, "Las réplicas se usan para escribir, tampoco", "replicas"),
        Arguments.of(TermLanguage.EN, "The session is stored on the server, never", "session"),
        Arguments.of(TermLanguage.PT, "A sessão fica no servidor, nunca", "servidor"));
  }

  @ParameterizedTest
  @MethodSource("negationsThatCloseTheClause")
  void aNegationThatClosesTheClauseNegatesWhatCameBefore(TermLanguage language, String text,
      String term) {
    Negation.Polarity polarity = Negation.of(text, plain(language));

    assertThat(polarity.negated()).contains(term);
    assertThat(polarity.affirmed()).isEmpty();
  }

  static Stream<Arguments> alternatives() {
    return Stream.of(
        Arguments.of(TermLanguage.ES, "Decide si la sesión se guarda o no", "sesion"),
        Arguments.of(TermLanguage.EN, "It decides whether the session is stored or not", "session"),
        Arguments.of(TermLanguage.PT, "Decide se a sessão fica ou não", "sessao"));
  }

  @ParameterizedTest
  @MethodSource("alternatives")
  void anAlternativeAtTheEndIsNotANegation(TermLanguage language, String text, String term) {
    Negation.Polarity polarity = Negation.of(text, plain(language));

    assertThat(polarity.affirmed()).contains(term);
    assertThat(polarity.negated()).isEmpty();
  }

  static Stream<Arguments> negatingWords() {
    return Stream.of(
        Arguments.of(TermLanguage.ES, "Es falso que la sesión se guarda en el servidor", "falso",
            "servidor"),
        Arguments.of(TermLanguage.ES, "Es incorrecta la idea de guardar la sesión", "incorrecta",
            "sesion"),
        Arguments.of(TermLanguage.EN, "The request lacks a token", "lacks", "token"),
        Arguments.of(TermLanguage.EN, "It is false that the server keeps state", "false", "state"),
        Arguments.of(TermLanguage.PT, "É falso que o servidor guarda o estado", "falso", "estado"));
  }

  // "Falso" niega lo que sigue y sigue siendo un término de la respuesta.
  @ParameterizedTest
  @MethodSource("negatingWords")
  void aNegatingWordNegatesWhatFollowsAndIsATerm(TermLanguage language, String text,
      String negatingWord, String term) {
    Negation.Polarity polarity = Negation.of(text, plain(language));

    assertThat(polarity.negated()).contains(term);
    assertThat(polarity.affirmed()).contains(negatingWord).doesNotContain(term);
  }

  // Revisión del PR #447: "falso positivo" y "falsos positivos" niegan igual, así un término de
  // la referencia en plural se cruza con el de la respuesta en singular.
  @Test
  void aNegatingWordNegatesTheSameInSingularAndPlural() {
    TermAnalyzer spanish = new TermAnalyzer(TermLanguage.ES, LightStemmer.INSTANCE);

    Negation.Polarity singular = Negation.of("Un falso positivo de la alarma", spanish);
    Negation.Polarity plural = Negation.of("Los falsos positivos de las alarmas", spanish);

    assertThat(plural.negated()).isEqualTo(singular.negated()).contains("posit", "alarm");
    assertThat(Negation.of("Respuestas incorrectas sobre el estado", plain(TermLanguage.ES)).negated())
        .contains("estado");
    assertThat(Negation.of("Respostas incorretas sobre o estado", plain(TermLanguage.PT)).negated())
        .contains("estado");
  }

  @Test
  void aNegatingWordAtTheEndDoesNotNegateWhatCameBefore() {
    Negation.Polarity polarity = Negation.of("Ese enfoque de caché es incorrecto",
        plain(TermLanguage.ES));

    assertThat(polarity.affirmed()).containsExactlyInAnyOrder("enfoque", "cache", "incorrecto");
    assertThat(polarity.negated()).isEmpty();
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
