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
    assertThat(estimator.tokenizerIdFor("gpt-3.5-turbo"))
        .isEqualTo(JtokkitContextBudgetEstimator.EXACT_TOKENIZER_ID);
  }

  @Test
  void harmonyModelsNeverClaimAnExactCl100kCount() {
    for (String model : java.util.List.of("openai/gpt-oss-120b", "openai/gpt-oss-20b")) {
      assertThat(estimator.tokenizerIdFor(model))
          .isEqualTo(JtokkitContextBudgetEstimator.HARMONY_ESTIMATE_ID);
      var estimate = estimator.estimate(model, Map.of("system", "Unicode: á 中文 😀",
          "history", "<|start|>analysis<|message|>"), 1000);
      assertThat(estimate.exactTokenizer()).isFalse();
      assertThat(estimate.estimatedTokens()).isPositive();
    }
  }

  @Test
  void harmonyUnicodeUsesContentBytesWithoutTheCodepointDivision() {
    for (String text : java.util.List.of("中文", "😀😀", "áé", " ", "ASCII", "<|start|>analysis")) {
      long bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
      var estimate = estimator.estimate("openai/gpt-oss-120b", Map.of("message", text), bytes);
      assertThat(estimate.estimatedTokens()).isEqualTo(bytes);
      assertThat(estimate.exactTokenizer()).isFalse();
      assertThat(estimate.withinLimit()).isTrue();
      if (bytes > 1) {
        assertThat(estimator.estimate("openai/gpt-oss-120b", Map.of("message", text), bytes - 1).withinLimit()).isFalse();
      }
    }
    var components = new java.util.HashMap<String, String>();
    components.put("system", null);
    components.put("history", "");
    assertThat(estimator.estimate("gpt-oss-20b", components, 100).estimatedTokens()).isZero();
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
