package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GatewayBudgetPropertiesCodeAgentTest {
  @Test
  void theCodeAgentKeyBindsToItsOwnLimit() {
    var limit = new GatewayBudgetProperties.Limit();
    limit.setMaxCalls(11);
    limit.setMaxCostUsd(new BigDecimal("2"));
    var properties = new GatewayBudgetProperties();
    properties.setLimits(Map.of("code-agent", limit));

    assertThat(properties.overrides()).containsOnlyKeys(ModelFunction.CODE_AGENT);
  }

  @Test
  void theShippedConfigurationDeclaresTheCodeAgentBudgetApartFromTheTutor() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Config.class)
        .run(context -> {
          var limit = context.getBean(GatewayBudgetProperties.class).overrides().get(ModelFunction.CODE_AGENT);
          assertThat(limit.maxCalls()).isEqualTo(5000);
          assertThat(limit.maxCostUsd()).isEqualByComparingTo("10");
        });
  }

  @EnableConfigurationProperties(GatewayBudgetProperties.class)
  static class Config { }
}
