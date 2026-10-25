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

  @Test
  void aPersonalKeyAdmitsOnlyTheRecommendedModelsOfAFunctionThatHasThem() {
    assertThat(RecommendedModels.admits("openai/gpt-oss-120b", ModelFunction.TUTOR)).isTrue();
    assertThat(RecommendedModels.admits(" OpenAI/GPT-OSS-120B ", ModelFunction.GENERATOR)).isTrue();
    assertThat(RecommendedModels.admits("openai/gpt-oss-20b", ModelFunction.MODERATOR)).isTrue();
    assertThat(RecommendedModels.admits("openai/gpt-oss-20b", ModelFunction.TUTOR)).isFalse();
    assertThat(RecommendedModels.admits("openai/gpt-oss-120b", ModelFunction.MODERATOR)).isFalse();
    assertThat(RecommendedModels.admits(null, ModelFunction.TUTOR)).isFalse();
    assertThat(RecommendedModels.recommendedFor(ModelFunction.SOCIAL_MODERATION))
        .containsExactly("omni-moderation-latest", "openai/gpt-oss-safeguard-20b");
  }

  @Test
  void aPersonalKeyAdmitsAnyModelWhereTheFunctionHasNoRecommendation() {
    for (ModelFunction function : new ModelFunction[] {ModelFunction.AUTHORING, ModelFunction.PRACTICAL_GRADER,
        ModelFunction.OPEN_ANSWER_GRADER, ModelFunction.AGENT}) {
      assertThat(RecommendedModels.recommendedFor(function)).as(function.name()).isEmpty();
      assertThat(RecommendedModels.admits("z-ai/glm-4.5", function)).as(function.name()).isTrue();
      assertThat(RecommendedModels.admits(null, function)).as(function.name()).isTrue();
    }
  }
}
