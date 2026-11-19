package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ModelFamilyTest {
  @Test
  void theLineIsThePrefixBeforeTheFirstDashOrDigit() {
    assertThat(ModelFamily.lineOf("deepseek-v4.1-flash")).isEqualTo("deepseek");
    assertThat(ModelFamily.lineOf("gpt-6-luna")).isEqualTo("gpt");
    assertThat(ModelFamily.lineOf("qwen3.8-flash")).isEqualTo("qwen");
    assertThat(ModelFamily.lineOf("openai/GPT-4o")).isEqualTo("gpt");
  }

  @Test
  void aMissingModelHasNoLineAndNoFamily() {
    assertThat(ModelFamily.lineOf(null)).isEmpty();
    assertThat(ModelFamily.lineOf("  ")).isEmpty();
    assertThat(ModelFamily.same(null, null)).isFalse();
    assertThat(ModelFamily.same("gpt-6", null)).isFalse();
  }

  @Test
  void sameLineIsTheSameFamilyWhateverTheVersionOrTheProvider() {
    assertThat(ModelFamily.same("gpt-6-luna", "gpt-oss-120b")).isTrue();
    assertThat(ModelFamily.same("openai/gpt-4o", "gpt-6-luna")).isTrue();
    assertThat(ModelFamily.same("deepseek-v4.1-flash", "gpt-6-luna")).isFalse();
    assertThat(ModelFamily.same("deepseek-v4.1-flash", "qwen3.8-flash")).isFalse();
  }
}
