package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OpenAnswerSupportTest {

  @Test
  void wordsAreLowercasedWithoutAccentsOrPunctuation() {
    assertThat(AnswerTerms.words("¡La NORMALIZACIÓN, evita (redundancia)!"))
        .containsExactly("la", "normalizacion", "evita", "redundancia");
  }

  @Test
  void contentWordsDropStopwordsAndShortWords() {
    assertThat(AnswerTerms.contentWords("El índice de la tabla es un árbol B"))
        .containsExactly("indice", "tabla", "arbol");
  }

  @Test
  void blankTextHasNoWords() {
    assertThat(AnswerTerms.words(null)).isEmpty();
    assertThat(AnswerTerms.words("   ")).isEmpty();
    assertThat(AnswerTerms.contentWords("de la que")).isEmpty();
  }

  @Test
  void stopwordsAreRecognizedNormalized() {
    assertThat(AnswerTerms.isStopword("tambien")).isTrue();
    assertThat(AnswerTerms.isStopword("transaccion")).isFalse();
  }

  @ParameterizedTest
  @CsvSource({
    "persistencia, persistencia, 0",
    "persistensia, persistencia, 1",
    "transacciones, transaccion, 2",
    "hash, has, 1",
    "'', abc, 3",
    "abc, '', 3",
    "kitten, sitting, 3"
  })
  void editDistanceCountsSingleLetterEdits(String left, String right, int expected) {
    assertThat(EditDistance.between(left, right)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({
    "hash, 3, 0",
    "tabla, 3, 1",
    "indexado, 3, 1",
    "persistencia, 3, 2",
    "persistencia, 1, 1",
    "persistencia, 0, 0"
  })
  void allowedTyposDependOnTheTermLengthAndTheCap(String term, int cap, int expected) {
    assertThat(EditDistance.allowedFor(term, cap)).isEqualTo(expected);
  }

  @Test
  void keyTermsPutTheReferenceAnswerFirstAndThenTheMostFrequent() {
    var terms = KeyTerms.of(
        List.of(
            "El aislamiento evita que una transacción vea cambios de otra transacción.",
            "Cada transacción tiene su aislamiento; el bloqueo protege los cambios."),
        "Las transacciones concurrentes no se ven",
        2);

    assertThat(terms).containsExactly("transacciones", "concurrentes", "ven", "transaccion",
        "aislamiento");
  }

  @Test
  void keyTermsDoNotRepeatAndTiesKeepTheFirstOccurrence() {
    var terms = KeyTerms.of(List.of("tabla indice clave", "clave tabla"), "tabla", 3);

    assertThat(terms).containsExactly("tabla", "clave", "indice");
  }

  @Test
  void aLongReferenceAnswerContributesAtMostItsCapOfTerms() {
    var words = new StringBuilder("indice indice ");
    for (int i = 0; i < KeyTerms.MAX_REFERENCE_TERMS * 2; i++) {
      words.append("termino").append((char) ('a' + i % 26)).append((char) ('a' + i / 26))
          .append(' ');
    }

    var terms = KeyTerms.of(List.of("tabla"), words.toString(), 1);

    assertThat(terms).hasSize(KeyTerms.MAX_REFERENCE_TERMS + 1)
        .startsWith("indice")
        .endsWith("tabla");
  }

  @Test
  void statementTermsComeBeforeTheMostFrequentFragmentTerms() {
    var terms = KeyTerms.of(
        List.of("indice hash tabla arbol bloqueo mutex transaccion bloqueo transaccion bloqueo"),
        null,
        "¿Qué es el bloqueo?",
        3);

    assertThat(terms).startsWith("bloqueo");
  }

  @Test
  void statementTermsRespectTheMaterialCap() {
    var terms = KeyTerms.of(
        List.of("indice hash tabla arbol bloqueo mutex transaccion concurrencia"),
        null,
        "Explicá el indice, el hash, la tabla, el arbol, el bloqueo y el mutex",
        2);

    assertThat(terms).hasSize(2).startsWith("indice", "hash");
  }

  @Test
  void keyTermsWithoutMaterialOrReferenceAreEmpty() {
    assertThat(KeyTerms.of(List.of(), null, 5)).isEmpty();
  }

  @Test
  void keyTermsNeedAPositiveLimit() {
    assertThatIllegalArgumentException().isThrownBy(() -> KeyTerms.of(List.of("tabla"), null, 0));
  }

  @Test
  void aCoherentToleranceIsAccepted() {
    var tolerance = new CoverageTolerance(0.7, 0.3, 2);

    assertThat(tolerance.acceptCoverage()).isEqualTo(0.7);
    assertThat(new CoverageTolerance(1, 0, 3).maxEditDistance()).isEqualTo(3);
  }

  @ParameterizedTest
  @CsvSource({
    "1.1, 0.3, 2",
    "0.7, -0.1, 2",
    "0.5, 0.5, 2",
    "0.3, 0.7, 2",
    "0.7, 0.3, -1",
    "0.7, 0.3, 4"
  })
  void anIncoherentToleranceIsRejected(double accept, double reject, int distance) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new CoverageTolerance(accept, reject, distance));
  }

  @Test
  void aVerdictCopiesItsLists() {
    var matched = new ArrayList<>(List.of("tabla"));
    var verdict = new CorrectionVerdict(false, true, ReviewReason.PARTIAL_COVERAGE, 0.5, matched,
        List.of("clave"));

    matched.add("indice");

    assertThat(verdict.matchedTerms()).containsExactly("tabla");
    assertThatThrownBy(() -> verdict.missingTerms().add("x"))
        .isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void aVerdictNeedsAReason() {
    assertThatNullPointerException()
        .isThrownBy(() -> new CorrectionVerdict(false, true, null, null, List.of(), List.of()));
  }
}
