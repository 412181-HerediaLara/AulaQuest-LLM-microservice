package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer.EmbeddingOpenAnswerSimilarity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer.GatewayOpenAnswerJudge;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerAiProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class OpenAnswerAiConfigurationTest {

  private final OpenAnswerAiConfiguration configuration =
      new OpenAnswerAiConfiguration(new ObjectMapper());
  private final OpenAnswerAiProperties properties =
      new OpenAnswerAiProperties(true, 0.85, 0.6, 0.8, Duration.ofSeconds(5),
          Duration.ofSeconds(15), Duration.ofSeconds(2), null);

  @Test
  void theSimilarityUsesEmbeddingsThroughTheGateway() {
    assertThat(configuration.openAnswerSimilarity(
            mock(EmbeddingInvocationService.class), properties))
        .isInstanceOf(EmbeddingOpenAnswerSimilarity.class);
  }

  @Test
  void theJudgeUsesTheEvaluatorModelThroughTheGateway() {
    assertThat(configuration.openAnswerJudge(
            mock(FunctionModelConfigRepository.class),
            mock(ModelDeploymentRepository.class),
            mock(ModelInvocationPort.class),
            GatewayExecutor.disabled(),
            properties))
        .isInstanceOf(GatewayOpenAnswerJudge.class);
  }
}
