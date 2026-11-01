package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import org.junit.jupiter.api.Test;

class ModerationGatewayProvidersTest {

  @Test
  void mapsTheTwoModerationProvidersToTheirOwnGatewayKeys() {
    assertThat(ModerationGatewayProviders.keyOf("llama-guard")).isEqualTo("groq-moderation");
    assertThat(ModerationGatewayProviders.keyOf("omni-moderation")).isEqualTo("openai-moderation");
    assertThat(ModerationGatewayProviders.keyOf("  LLAMA-GUARD ")).isEqualTo("groq-moderation");
    assertThat(ModerationGatewayProviders.knownProviders())
        .containsExactly("jev", "llama-guard", "omni-moderation", "onnx-toxicity");
  }

  @Test
  void batchCallsGetTheirOwnKeySoTheyDoNotShareABreakerWithTheChat() {
    assertThat(ModerationGatewayProviders.keyOf("llama-guard", ModelFunction.SOCIAL_MODERATION_BATCH))
        .isEqualTo("groq-moderation-batch");
    assertThat(ModerationGatewayProviders.keyOf("omni-moderation", ModelFunction.SOCIAL_MODERATION_BATCH))
        .isEqualTo("openai-moderation-batch");
    assertThat(ModerationGatewayProviders.keyOf("llama-guard", ModelFunction.SOCIAL_MODERATION))
        .isEqualTo("groq-moderation");
    assertThat(ModerationGatewayProviders.keyOf("llama-guard", ModelFunction.SOCIAL_MODERATION_QUEUE))
        .isEqualTo("groq-moderation-queue");
    assertThat(ModerationGatewayProviders.keyOf("omni-moderation", ModelFunction.SOCIAL_MODERATION_QUEUE))
        .isEqualTo("openai-moderation-queue");
    assertThat(ModerationGatewayProviders.keyOf("custom", ModelFunction.SOCIAL_MODERATION_BATCH))
        .isEqualTo("custom-moderation-batch");
  }

  /** Un id desconocido nunca cae en la clave de otro proveedor ni en la del tutor. */
  @Test
  void anUnmappedIdGetsItsOwnKeyAndNeverSharesABreaker() {
    assertThat(ModerationGatewayProviders.keyOf("custom")).isEqualTo("custom-moderation");
    assertThat(ModerationGatewayProviders.keyOf(null)).isEqualTo("unknown-moderation");
    assertThat(ModerationGatewayProviders.keyOf(" ")).isEqualTo("unknown-moderation");
    assertThat(ModerationGatewayProviders.keyOf("custom"))
        .isNotIn("groq-moderation", "openai-moderation", "openai-compatible");
  }
}
