package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AiCorrectionDomainTest {

  private final SimilarityBands bands = new SimilarityBands(0.85, 0.6);

  @ParameterizedTest
  @CsvSource({
    "0.85, ACCEPT",
    "0.99, ACCEPT",
    "0.84, GRAY",
    "0.6, GRAY",
    "0.59, REJECT",
    "0.0, REJECT"
  })
  void aSimilarityFallsInItsBand(double similarity, SimilarityBand expected) {
    assertThat(bands.classify(similarity)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({"0.6, 0.6", "0.5, 0.7", "1.1, 0.5", "0.8, -0.1"})
  void incoherentBandsAreRejected(double acceptAt, double rejectBelow) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new SimilarityBands(acceptAt, rejectBelow));
  }

  @Test
  void aRubricEvaluationKeepsItsScoreJustificationAndTraceability() {
    var evaluation = new RubricEvaluation(false, 0.5, "Le falta explicar.", "model-x", "v1");

    assertThat(evaluation.correct()).isFalse();
    assertThat(evaluation.score()).isEqualTo(0.5);
    assertThat(evaluation.justification()).isEqualTo("Le falta explicar.");
    assertThat(evaluation.model()).isEqualTo("model-x");
    assertThat(evaluation.promptVersion()).isEqualTo("v1");
    assertThat(new RubricEvaluation(true, 1, "j".repeat(RubricEvaluation.JUSTIFICATION_MAX_CHARS), "m", "v")
        .score()).isEqualTo(1.0);
  }

  @ParameterizedTest
  @CsvSource({"-0.1", "1.1", "NaN"})
  void aRubricScoreOutOfRangeIsRejected(double score) {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new RubricEvaluation(true, score, "j", "m", "v"));
  }

  @Test
  void aRubricEvaluationNeedsAJustificationAndItsTraceability() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new RubricEvaluation(true, 1, null, "m", "v"));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new RubricEvaluation(true, 1, " ", "m", "v"));
    assertThatIllegalArgumentException().isThrownBy(() -> new RubricEvaluation(
        true, 1, "j".repeat(RubricEvaluation.JUSTIFICATION_MAX_CHARS + 1), "m", "v"));
    org.assertj.core.api.Assertions.assertThatNullPointerException()
        .isThrownBy(() -> new RubricEvaluation(true, 1, "j", null, "v"));
    org.assertj.core.api.Assertions.assertThatNullPointerException()
        .isThrownBy(() -> new RubricEvaluation(true, 1, "j", "m", null));
  }

  @Test
  void theCosineOfEqualVectorsIsOne() {
    assertThat(VectorCosine.between(new float[] {1, 2, 3}, new float[] {2, 4, 6}))
        .isCloseTo(1.0, within(1e-6));
  }

  @Test
  void orthogonalOrOppositeVectorsHaveNoSimilarity() {
    assertThat(VectorCosine.between(new float[] {1, 0}, new float[] {0, 1})).isZero();
    assertThat(VectorCosine.between(new float[] {1, 0}, new float[] {-1, 0})).isZero();
  }

  @Test
  void emptyOrZeroVectorsHaveNoSimilarity() {
    assertThat(VectorCosine.between(null, new float[] {1})).isZero();
    assertThat(VectorCosine.between(new float[] {}, new float[] {1})).isZero();
    assertThat(VectorCosine.between(new float[] {0, 0}, new float[] {1, 1})).isZero();
  }

  @Test
  void vectorsOfDifferentDimensionsAreRejected() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> VectorCosine.between(new float[] {1}, new float[] {1, 2}));
  }

  @Test
  void theUnavailableExceptionKeepsItsCause() {
    var cause = new IllegalStateException("caído");

    var exception = new AiCorrectionUnavailableException("sin IA", cause);

    assertThat(exception).hasMessage("sin IA").hasCause(cause);
  }
}
