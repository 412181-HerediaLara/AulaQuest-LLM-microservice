package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Reglas de los términos clave del 2026-11-06: el material no diluye la respuesta modelo y el
 * enunciado no cuenta. Las de antes siguen disponibles con {@link KeyTermsRules#legacy}. */
class KeyTermsRulesTest {

  private static final String STATEMENT = "¿Qué es una pila?";
  private static final String MODEL = "Una pila es una estructura LIFO: apilar y desapilar.";
  private static final List<String> MATERIAL = List.of(
      "La pila guarda elementos en memoria contigua o enlazada, según la implementación elegida.");

  @Test
  void withAModelAnswerTheMaterialAddsNothingAndTheStatementDoesNotCount() {
    var terms = KeyTerms.of(MATERIAL, MODEL, STATEMENT, new KeyTermsRules(10, 0, true, true));

    assertThat(terms).containsExactly("estructura", "lifo", "apilar", "desapilar");
  }

  @Test
  void withAModelAnswerTheMaterialCanStillAddAFewTerms() {
    var terms = KeyTerms.of(MATERIAL, MODEL, STATEMENT, new KeyTermsRules(10, 2, true, true));

    assertThat(terms).hasSize(6).startsWith("estructura", "lifo", "apilar", "desapilar")
        .doesNotContain("pila");
  }

  @Test
  void withoutAModelAnswerTheMaterialUsesItsWholeLimitWithoutTheStatement() {
    var terms = KeyTerms.of(MATERIAL, null, STATEMENT, new KeyTermsRules(3, 0, true, true));

    assertThat(terms).hasSize(3).doesNotContain("pila");
  }

  @Test
  void ifExcludingTheStatementLeavesNoTermsTheStatementCounts() {
    var terms = KeyTerms.of(List.of(), "Una pila.", STATEMENT, new KeyTermsRules(10, 0, true, true));

    assertThat(terms).containsExactly("pila");
  }

  @Test
  void aModelAnswerMadeOnlyOfStatementWordsLeavesTheMaterialItsWholeLimit() {
    var terms = KeyTerms.of(MATERIAL, "Una pila.", STATEMENT, new KeyTermsRules(2, 0, true, true));

    assertThat(terms).hasSize(2).doesNotContain("pila");
  }

  // Registro 2026-11-16: con respuesta modelo, la palabra del enunciado vuelve como término que
  // solo cuenta junto a otros.
  @Test
  void withTheConditionalStatementTheModelAnswerKeepsTheStatementWord() {
    var rules = new KeyTermsRules(10, 0, true, true, true);
    var terms = KeyTerms.of(MATERIAL, MODEL, STATEMENT, rules);

    assertThat(terms).containsExactly("estructura", "lifo", "apilar", "desapilar", "pila");
    assertThat(KeyTerms.statementTermsOf(terms, STATEMENT, rules, TermAnalyzer.SPANISH))
        .containsExactly("pila");
  }

  // Sin respuesta modelo no vuelve: con el material buscado aprobó una incorrecta.
  @Test
  void withoutAModelAnswerTheConditionalStatementAddsNothing() {
    var rules = new KeyTermsRules(3, 0, true, true, true);
    var terms = KeyTerms.of(MATERIAL, null, STATEMENT, rules);

    assertThat(terms).hasSize(3).doesNotContain("pila");
    assertThat(KeyTerms.statementTermsOf(terms, STATEMENT, rules, TermAnalyzer.SPANISH)).isEmpty();
  }

  // Apagado por defecto en el constructor de antes, y sin efecto si el enunciado ya cuenta o si
  // todos los términos son del enunciado.
  @Test
  void theConditionalStatementIsOnlyForExcludedStatementsWithOtherTerms() {
    assertThat(new KeyTermsRules(10, 0, true, true).statementTermsWhenCovered()).isFalse();
    assertThat(KeyTerms.statementTermsOf(List.of("pila", "lifo"), STATEMENT,
        new KeyTermsRules(10, 0, true, false, true), TermAnalyzer.SPANISH)).isEmpty();
    assertThat(KeyTerms.statementTermsOf(List.of("pila"), STATEMENT,
        new KeyTermsRules(10, 0, true, true, true), TermAnalyzer.SPANISH)).isEmpty();
  }

  @Test
  void theLegacyRulesGiveTheSameTermsAsBefore() {
    assertThat(KeyTerms.of(MATERIAL, MODEL, STATEMENT, KeyTermsRules.legacy(10, true)))
        .isEqualTo(KeyTerms.of(MATERIAL, MODEL, STATEMENT, 10))
        .contains("pila");
    assertThat(KeyTermsRules.legacy(7, false))
        .isEqualTo(new KeyTermsRules(7, 7, false, false));
  }

  @Test
  void theLimitsHaveToMakeSense() {
    assertThatIllegalArgumentException().isThrownBy(() -> new KeyTermsRules(0, 0, true, true));
    assertThatIllegalArgumentException().isThrownBy(() -> new KeyTermsRules(10, -1, true, true));
    assertThatIllegalArgumentException().isThrownBy(() -> new KeyTermsRules(10, 11, true, true));
  }

  // Registro 2026-11-19: sin tope, la respuesta modelo aporta todos sus términos y el final no queda afuera.
  @Test
  void withoutTheCapALongModelAnswerKeepsTheTermsOfItsEnd() {
    String model = "Exponen una operación asincrónica como un objeto con estado que se lee con signals (value, "
        + "hasValue, isLoading, error, status). httpResource es para consultas HTTP y no sirve para mutaciones "
        + "(POST, PUT, DELETE), que siguen con HttpClient.";
    String statement = "¿Qué son resource() y httpResource()?";

    var capped = KeyTerms.of(List.of(), model, statement, new KeyTermsRules(10, 0, true, true, false, false));
    var unlimited = KeyTerms.of(List.of(), model, statement, new KeyTermsRules(10, 0, true, true, false, true));

    assertThat(capped).hasSize(KeyTerms.MAX_REFERENCE_TERMS).doesNotContain("httpclient", "delete");
    assertThat(unlimited).hasSizeGreaterThan(KeyTerms.MAX_REFERENCE_TERMS).contains("httpclient", "delete");
    assertThat(new KeyTermsRules(10, 0, true, true, true).unlimitedReferenceTerms()).isFalse();
  }
}
