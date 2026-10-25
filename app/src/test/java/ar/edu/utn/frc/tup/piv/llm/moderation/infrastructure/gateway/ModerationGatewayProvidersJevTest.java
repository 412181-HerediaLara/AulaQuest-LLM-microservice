package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import org.junit.jupiter.api.Test;

/** Pruebas para la clave del gateway y breaker asociados al clasificador Jev. */
class ModerationGatewayProvidersJevTest {

  @Test
  void mapsJevToItsOwnGatewayKey() {
    assertThat(ModerationGatewayProviders.keyOf("jev")).isEqualTo("jev-moderation");
    assertThat(ModerationGatewayProviders.keyOf("  JEV  ")).isEqualTo("jev-moderation");
    assertThat(ModerationGatewayProviders.knownProviders()).contains("jev");
  }

  @Test
  void queuesAndBatchCallsGetTheirOwnSuffixedKeys() {
    assertThat(ModerationGatewayProviders.keyOf("jev", ModelFunction.SOCIAL_MODERATION_QUEUE))
        .isEqualTo("jev-moderation-queue");
    assertThat(ModerationGatewayProviders.keyOf("jev", ModelFunction.SOCIAL_MODERATION_BATCH))
        .isEqualTo("jev-moderation-batch");
    assertThat(ModerationGatewayProviders.keyOf("jev", ModelFunction.SOCIAL_MODERATION))
        .isEqualTo("jev-moderation");
  }
}
