package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationBreakerStatePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.GatewayModerationAvailability;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.ModerationGatewayFactory;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.ModerationProviderResilience;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** El flag {@code llm.moderation.via-gateway} elige un solo camino de resiliencia. */
class ModerationViaGatewayFlagTest {

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withUserConfiguration(
          ModerationRoundRobinConfig.class,
          ModerationClassifierSource.class,
          ModerationRoutingProperties.class,
          ModerationProviderResilience.class,
          ModerationGatewayFactory.class,
          GatewayModerationAvailability.class)
      .withBean(SeverityClassifier.class, () -> new SeverityClassifier(Map.of()))
      .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
      .withBean(GatewayExecutor.class, () -> mock(GatewayExecutor.class))
      .withBean("fakeClassifier", ModerationClassifierPort.class, () -> request -> ClassificationResult.allow("x"));

  @Test
  void withoutTheFlagTheModerationBreakerStaysAndTheGatewayIsNotInvolved() {
    runner.run(context -> {
      assertThat(context).hasSingleBean(ModerationProviderResilience.class);
      assertThat(context).doesNotHaveBean(ModerationGatewayFactory.class);
      assertThat(context).doesNotHaveBean(GatewayModerationAvailability.class);
      assertThat(context.getBean(ModerationBreakerStatePort.class)).isInstanceOf(ModerationProviderResilience.class);
      assertThat(context.getBean("moderationRouter")).isInstanceOf(RoundRobinModerationRouter.class);
      assertThat(context.getBean("moderationWorkerRouter")).isInstanceOf(RoundRobinModerationRouter.class);
    });
  }

  @Test
  void withTheFlagOffExplicitlyItBehavesTheSame() {
    runner.withPropertyValues("llm.moderation.via-gateway=false").run(context -> {
      assertThat(context).hasSingleBean(ModerationProviderResilience.class);
      assertThat(context).doesNotHaveBean(GatewayModerationAvailability.class);
    });
  }

  @Test
  void withTheFlagOnTheGatewayBreakerIsTheOnlyOneAndBothRoutersAreRegisteredOnce() {
    runner.withPropertyValues("llm.moderation.via-gateway=true").run(context -> {
      assertThat(context).doesNotHaveBean(ModerationProviderResilience.class);
      assertThat(context).hasSingleBean(ModerationGatewayFactory.class);
      assertThat(context).hasSingleBean(GatewayModerationAvailability.class);
      assertThat(context.getBean(ModerationBreakerStatePort.class)).isInstanceOf(GatewayModerationAvailability.class);
      assertThat(context.getBeansOfType(RoundRobinModerationRouter.class)).containsOnlyKeys(
          "moderationRouter", "moderationWorkerRouter");
    });
  }
}
