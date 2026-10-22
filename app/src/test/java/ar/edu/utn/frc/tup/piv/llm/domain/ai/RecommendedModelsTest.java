package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RecommendedModelsTest {
  @Test
  void eachFunctionHasItsRecommendedModel() {
    assertThat(RecommendedModels.functionsFor("openai/gpt-oss-120b")).containsExactly("tutor", "generator");
    assertThat(RecommendedModels.functionsFor("qwen/qwen3.8-27b")).containsExactly("evaluator");
    assertThat(RecommendedModels.functionsFor("openai/gpt-oss-20b")).containsExactly("moderator");
    assertThat(RecommendedModels.functionsFor("openai/gpt-oss-safeguard-20b"))
        .containsExactly("social_moderation");
    assertThat(RecommendedModels.functionsFor("omni-moderation-latest")).containsExactly("social_moderation");
  }

  @Test
  void theIdIgnoresCaseAndSurroundingSpaces() {
    assertThat(RecommendedModels.functionsFor(" OpenAI/GPT-OSS-120B ")).containsExactly("tutor", "generator");
  }

  @ParameterizedTest
  @ValueSource(strings = {"meta-llama/llama-3.3-70b-instruct", "openai/gpt-oss-120b:free",
      "gpt-oss-120b", "z-ai/glm-4.5", "  ", ""})
  void anyOtherModelIsNotRecommended(String id) {
    assertThat(RecommendedModels.functionsFor(id)).isEmpty();
  }

  @Test
  void aMissingIdIsNotRecommended() {
    assertThat(RecommendedModels.functionsFor(null)).isEmpty();
  }
}
