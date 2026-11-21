package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

// Registro 2026-11-19: los términos que deja el docente al corregir, con sus sinónimos, reemplazan a los
// automáticos.
class TeacherKeyTermsTest {

  private static final CoverageTolerance TOLERANCE = new CoverageTolerance(0.7, 0.3, 2);

  private static final TermAnalyzer SPANISH = new TermAnalyzer(TermLanguage.ES, LightStemmer.INSTANCE);

  private static final List<TeacherKeyTerm> COUNTER = List.of(
      new TeacherKeyTerm("acumula", List.of("acumulativo")),
      new TeacherKeyTerm("sube", List.of("aumenta", "incrementa")),
      new TeacherKeyTerm("bajar", List.of("disminuye")),
      new TeacherKeyTerm("valor puntual", List.of("instante")));

  private static CorrectionVerdict correct(String answer, List<TeacherKeyTerm> terms) {
    KeyTerms.TeacherTerms teacher = KeyTerms.ofTeacher(terms, SPANISH);
    CoverageRules rules = CoverageRules.NONE.withAlternatives(teacher.alternatives());
    return CoverageCorrector.correct(answer, teacher.keys(), TOLERANCE, SPANISH, rules)
        .withTermsAs(teacher.surface());
  }

  @Test
  void eachTermIsTakenToItsStemAndShownAsTheTeacherWroteIt() {
    KeyTerms.TeacherTerms teacher = KeyTerms.ofTeacher(COUNTER, SPANISH);

    assertThat(teacher.keys()).hasSize(4);
    assertThat(teacher.surface()).containsValues("acumula", "sube", "bajar", "valor puntual");
    assertThat(teacher.keys()).anyMatch(key -> key.contains(KeyTerms.WORD_SEPARATOR));
  }

  @Test
  void aSynonymCountsAsTheTerm() {
    var verdict = correct(
        "El Counter es acumulativo y solo aumenta, el otro disminuye y el Gauge mide el valor del instante.",
        COUNTER);

    assertThat(verdict.reason()).isEqualTo(ReviewReason.FULL_COVERAGE);
    assertThat(verdict.matchedTerms()).containsExactly("acumula", "sube", "bajar", "valor puntual");
  }

  @Test
  void aTermOfSeveralWordsNeedsAllOfThem() {
    var withoutValue = correct("El Counter acumula, solo sube y puede bajar; el Gauge es puntual.", COUNTER);
    var withBoth = correct("El Counter acumula, solo sube y puede bajar; el Gauge da un valor puntual.", COUNTER);

    assertThat(withoutValue.missingTerms()).containsExactly("valor puntual");
    assertThat(withBoth.missingTerms()).isEmpty();
  }

  @Test
  void aMissingTermIsShownAsTheTeacherWroteIt() {
    var verdict = correct("El Counter solo sube.", COUNTER);

    assertThat(verdict.matchedTerms()).containsExactly("sube");
    assertThat(verdict.missingTerms()).containsExactly("acumula", "bajar", "valor puntual");
  }

  // Una palabra vacía o muy corta no se puede comparar: el término no cuenta, y uno repetido cuenta una vez.
  @Test
  void aTermWithoutContentWordsIsSkippedAndARepeatedOneCountsOnce() {
    KeyTerms.TeacherTerms teacher = KeyTerms.ofTeacher(List.of(
        new TeacherKeyTerm("de la", List.of()),
        new TeacherKeyTerm("Trazas", List.of("trazas", "registros")),
        new TeacherKeyTerm("trazas", List.of("logs"))), SPANISH);
    String key = SPANISH.contentWords("Trazas").get(0);

    assertThat(teacher.keys()).containsExactly(key);
    assertThat(teacher.surface()).isEqualTo(Map.of(key, "Trazas"));
    assertThat(teacher.alternatives()).isEqualTo(Map.of(key, SPANISH.contentWords("registros")));
  }

  // La negación sigue mirando la respuesta modelo: un término que ella afirma no cuenta negado.
  @Test
  void aNegatedTeacherTermDoesNotCountWhenTheModelAnswerAffirmsIt() {
    String reference = "El Counter acumula un valor que solo sube.";
    KeyTerms.TeacherTerms teacher = KeyTerms.ofTeacher(List.of(
        new TeacherKeyTerm("acumula", List.of()), new TeacherKeyTerm("sube", List.of("aumenta"))), SPANISH);
    CoverageRules rules = CoverageRules.of(true, false, reference, List.of(), teacher.keys(), SPANISH)
        .withAlternatives(teacher.alternatives());

    var negated = CoverageCorrector.correct("El Counter no acumula y no aumenta nunca.", teacher.keys(),
        TOLERANCE, SPANISH, rules);
    var affirmed = CoverageCorrector.correct("El Counter acumula y aumenta.", teacher.keys(), TOLERANCE, SPANISH,
        rules);

    assertThat(negated.matchedTerms()).isEmpty();
    assertThat(affirmed.reason()).isEqualTo(ReviewReason.FULL_COVERAGE);
  }

  @Test
  void aTermNeedsItsTextAndSynonymsAreOptional() {
    assertThatNullPointerException().isThrownBy(() -> new TeacherKeyTerm(null, List.of()));
    assertThat(new TeacherKeyTerm("sube", null).synonyms()).isEmpty();
  }
}
