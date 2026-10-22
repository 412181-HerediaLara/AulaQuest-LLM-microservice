package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationBreakerStatePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.DemoModerationClassifiers.DemoProviderState;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config.ModerationRoutingProperties;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationDecisionHistoryQuery;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ModerationDemoConsoleControllerTest {

  @Test
  void anUnknownProviderIsAnUnprocessableValidationFailureListingTheAllowedOnes() {
    var providers = new DemoProviderState();
    var controller = new ModerationDemoConsoleController(
        mock(ModerationGatewayAuthorization.class), providers,
        mock(ModerationBreakerStatePort.class), mock(ModerationRemoderationQueuePort.class),
        mock(ModerationDecisionHistoryQuery.class), mock(ModerationRoutingProperties.class));

    assertThatThrownBy(
            () -> controller.outage(new ModerationDemoConsoleController.OutageRequest(true, "gemini")))
        .satisfies(error -> {
          var coded = assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY);
          assertThat(coded.getMessage()).contains("Unknown provider 'gemini'");
          assertThat(coded.errors()).containsExactly(Map.of(
              "field", "provider", "code", "VALIDATION_INVALID_VALUE",
              "params", Map.of("allowed", providers.providers())));
        });
    assertThat(providers.providers()).noneMatch(providers::isDown);
  }
}
