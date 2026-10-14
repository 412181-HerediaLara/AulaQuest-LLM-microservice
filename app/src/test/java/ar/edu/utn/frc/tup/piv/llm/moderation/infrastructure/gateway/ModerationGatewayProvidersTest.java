package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ModerationGatewayProvidersTest {

  @Test
  void mapsTheTwoModerationProvidersToTheirOwnGatewayKeys() {
    assertThat(ModerationGatewayProviders.keyOf("llama-guard")).isEqualTo("groq-moderation");
    assertThat(ModerationGatewayProviders.keyOf("omni-moderation")).isEqualTo("openai-moderation");
    assertThat(ModerationGatewayProviders.keyOf("  LLAMA-GUARD ")).isEqualTo("groq-moderation");
    assertThat(ModerationGatewayProviders.knownProviders()).containsExactly("llama-guard", "omni-moderation");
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
