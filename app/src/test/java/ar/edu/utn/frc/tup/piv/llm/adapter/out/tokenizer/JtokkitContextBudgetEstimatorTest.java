package ar.edu.utn.frc.tup.piv.llm.adapter.out.tokenizer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class JtokkitContextBudgetEstimatorTest {
  private final JtokkitContextBudgetEstimator estimator = new JtokkitContextBudgetEstimator();

  @Test
  void identifiesTheExactEncodingForTheModelsItCountsExactly() {
    assertThat(estimator.tokenizerIdFor("gpt-4o-mini"))
        .isEqualTo(JtokkitContextBudgetEstimator.EXACT_TOKENIZER_ID);
    assertThat(estimator.tokenizerIdFor("openai/gpt-oss-120b"))
        .isEqualTo(JtokkitContextBudgetEstimator.EXACT_TOKENIZER_ID);
    assertThat(estimator.tokenizerIdFor("gpt-3.5-turbo"))
        .isEqualTo(JtokkitContextBudgetEstimator.EXACT_TOKENIZER_ID);
  }

  @Test
  void identifiesTheFallbackForTheRemainingModels() {
    assertThat(estimator.tokenizerIdFor("qwen/qwen3.8-27b"))
        .isEqualTo(JtokkitContextBudgetEstimator.FALLBACK_TOKENIZER_ID);
    assertThat(estimator.tokenizerIdFor("gemini-2.5-flash"))
        .isEqualTo(JtokkitContextBudgetEstimator.FALLBACK_TOKENIZER_ID);
    assertThat(estimator.tokenizerIdFor(null))
        .isEqualTo(JtokkitContextBudgetEstimator.FALLBACK_TOKENIZER_ID);
  }

  @Test
  void theIdentifierMatchesTheTokenizerThatActuallyCounts() {
    var components = Map.of("skill", "hola mundo");

    var exact = estimator.estimate("gpt-4o-mini", components, 1000);
    var approximate = estimator.estimate("qwen/qwen3.8-27b", components, 1000);

    assertThat(exact.exactTokenizer()).isTrue();
    assertThat(exact.estimatedTokens()).isPositive();
    assertThat(estimator.tokenizerIdFor("gpt-4o-mini"))
        .isEqualTo(JtokkitContextBudgetEstimator.EXACT_TOKENIZER_ID);
    assertThat(approximate.exactTokenizer()).isFalse();
    assertThat(approximate.estimatedTokens()).isEqualTo(3);
    assertThat(estimator.tokenizerIdFor("qwen/qwen3.8-27b"))
        .isEqualTo(JtokkitContextBudgetEstimator.FALLBACK_TOKENIZER_ID);
  }
}
