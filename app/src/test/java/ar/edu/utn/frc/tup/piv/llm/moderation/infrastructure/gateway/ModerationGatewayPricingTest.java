package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Un precio ausente se calcula como costo 0 en silencio: el application.yml real debe traer el de moderación. */
class ModerationGatewayPricingTest {

  @EnableConfigurationProperties(GatewayProperties.class)
  static class Props { }

  @Test
  void thePricesOfTheApplicationYmlGiveANonZeroCostForGroqAndZeroOnPurposeForOmni() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Props.class)
        .run(context -> {
          var calculator = new AiCallCostCalculator(context.getBean(GatewayProperties.class), null, null);

          BigDecimal groq = calculator.cost(ModerationGatewayProviders.GROQ_KEY, "openai/gpt-oss-safeguard-20b", 812, 96);

          assertThat(groq).isGreaterThan(BigDecimal.ZERO);
          assertThat(groq).isEqualByComparingTo(new BigDecimal("0.00054480"));
          assertThat(calculator.cost("groq-moderation-batch", "openai/gpt-oss-safeguard-20b", 812, 96))
              .isEqualByComparingTo(new BigDecimal("0.00054480"));
          assertThat(calculator.cost("groq-moderation-queue", "openai/gpt-oss-safeguard-20b", 812, 96))
              .isEqualByComparingTo(new BigDecimal("0.00054480"));
          assertThat(context.getBean(GatewayProperties.class).getPricing().getUsdPer1kTokens())
              .containsKeys("groq-moderation-queue", "openai-moderation-queue");
          assertThat(context.getBean(GatewayProperties.class).getPricing().getUsdPer1kTokens())
              .containsKeys(ModerationGatewayProviders.GROQ_KEY, ModerationGatewayProviders.OPENAI_KEY,
                  "openai-compatible");
          assertThat(calculator.cost(ModerationGatewayProviders.OPENAI_KEY, "omni-moderation-latest", 100, 0))
              .isEqualByComparingTo(BigDecimal.ZERO);
        });
  }
}
