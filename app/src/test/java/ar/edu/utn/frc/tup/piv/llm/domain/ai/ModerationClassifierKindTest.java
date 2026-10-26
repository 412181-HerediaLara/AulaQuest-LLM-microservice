package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class ModerationClassifierKindTest {

  @Test
  void theSafeguardAndOmniAreRecognisedWithTheirProviderIds() {
    assertThat(ModerationClassifierKind.of("openai/gpt-oss-safeguard-20b"))
        .contains(ModerationClassifierKind.SAFEGUARD);
    assertThat(ModerationClassifierKind.of(" Omni-Moderation-Latest "))
        .contains(ModerationClassifierKind.OPENAI_MODERATION);
    assertThat(ModerationClassifierKind.SAFEGUARD.providerId()).isEqualTo("llama-guard");
    assertThat(ModerationClassifierKind.OPENAI_MODERATION.providerId()).isEqualTo("omni-moderation");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"openai/gpt-oss-20b", "text-moderation-latest", "meta-llama/llama-guard-4-12b", "  "})
  void anyOtherModelIsNotAClassifier(String modelId) {
    assertThat(ModerationClassifierKind.of(modelId)).isEmpty();
  }
}
