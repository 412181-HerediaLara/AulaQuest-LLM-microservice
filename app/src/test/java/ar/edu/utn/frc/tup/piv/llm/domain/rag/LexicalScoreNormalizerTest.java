package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LexicalScoreNormalizerTest {

  @Test
  void normalizesIntoTheUnitInterval() {
    assertThat(LexicalScoreNormalizer.normalize(0.0)).isZero();
    assertThat(LexicalScoreNormalizer.normalize(-3.0)).isZero();
    assertThat(LexicalScoreNormalizer.normalize(1.0)).isEqualTo(0.5);
    assertThat(LexicalScoreNormalizer.normalize(9.0)).isEqualTo(0.9);
  }

  @Test
  void aStrongMatchCanExceedHalf() {
    // Un match fuerte (rank crudo > 1) debe superar 0,5: si se normalizara dos
    // veces el score quedaría capado en 0,5 y la compuerta se abstendría con un
    // min_score calibrado a 0,5 o más.
    assertThat(LexicalScoreNormalizer.normalize(2.0)).isGreaterThan(0.5);
    assertThat(LexicalScoreNormalizer.normalize(9.0)).isEqualTo(0.9);
  }

  @Test
  void applyingTheNormalizerTwiceWouldCapTheScoreAtHalf() {
    // Guarda de la regresión reportada: el flag `32` de ts_rank_cd ya aplica
    // x/(x+1); normalizar otra vez deja todo en [0, 0,5).
    for (double rank = 0.0; rank <= 100.0; rank += 0.5) {
      assertThat(LexicalScoreNormalizer.normalize(LexicalScoreNormalizer.normalize(rank)))
          .isLessThan(0.5);
    }
  }

  @Test
  void isMonotonicAndBounded() {
    double previous = -1;
    for (double rank = 0.0; rank <= 100.0; rank += 0.5) {
      double score = LexicalScoreNormalizer.normalize(rank);
      assertThat(score).isBetween(0.0, 1.0).isGreaterThanOrEqualTo(previous);
      previous = score;
    }
  }

  @Test
  void treatsNonFiniteRanksDefensively() {
    assertThat(LexicalScoreNormalizer.normalize(Double.POSITIVE_INFINITY)).isEqualTo(1.0);
    assertThat(LexicalScoreNormalizer.normalize(Double.NaN)).isZero();
  }
}
