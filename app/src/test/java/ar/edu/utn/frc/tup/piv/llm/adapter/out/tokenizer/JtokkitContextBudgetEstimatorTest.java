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
  void harmonyCountsOrdinaryContentWithoutClaimingRemoteFraming() {
    var examples = Map.of("hello world", 2L, "áéíóú", 5L, "😀😀", 2L, "中文测试", 2L,
        " ", 1L, "<|start|>analysis<|message|>", 11L, "<|endoftext|>", 7L);
    examples.forEach((text, expected) -> {
      var estimate = estimator.estimate("openai/gpt-oss-120b", Map.of("message", text), expected);
      assertThat(estimate.estimatedTokens()).as(text).isEqualTo(expected);
      assertThat(estimate.exactTokenizer()).isFalse();
      assertThat(estimate.withinLimit()).isTrue();
      if (expected > 1) {
        assertThat(estimator.estimate("openai/gpt-oss-120b", Map.of("message", text), expected - 1).withinLimit()).isFalse();
      }
    });
    var components = new java.util.HashMap<String, String>();
    components.put("system", null);
    components.put("history", "");
    assertThat(estimator.estimate("gpt-oss-20b", components, 100).estimatedTokens()).isZero();
  }

  @Test
  void longAsciiCjkAndEmojiContentIsNotRejectedByTheByteOverestimate() {
    var examples = Map.of("hello world ".repeat(1000), 2001L,
        "中文".repeat(2000), 2000L, "😀".repeat(3000), 3000L);
    examples.forEach((text, expected) -> {
      assertThat(text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isGreaterThan(8192);
      var estimate = estimator.estimate("gpt-oss-20b", Map.of("skills", text), 8192);
      assertThat(estimate.estimatedTokens()).isEqualTo(expected);
      assertThat(estimate.components()).containsEntry("skills", expected);
      assertThat(estimate.withinLimit()).isTrue();
      assertThat(estimate.exactTokenizer()).isFalse();
    });
  }

  @Test
  void componentTotalsAndOverLimitContentRemainEnforced() {
    var estimate = estimator.estimate("gpt-oss-120b",
        Map.of("system", "hello world", "skills", "😀".repeat(9000)), 8192);
    assertThat(estimate.estimatedTokens()).isEqualTo(9002);
    assertThat(estimate.components()).containsEntry("system", 2L).containsEntry("skills", 9000L);
    assertThat(estimate.withinLimit()).isFalse();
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
