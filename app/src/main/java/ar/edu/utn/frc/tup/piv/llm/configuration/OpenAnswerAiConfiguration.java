package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer.EmbeddingOpenAnswerSimilarity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer.GatewayOpenAnswerJudge;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerSimilarityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerAiProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Adaptadores del camino con IA del corrector (LLM-EP12-H02): solo existen
 * con el corrector y su camino con IA encendidos. */
@Configuration
@OpenAnswerCorrectionEnabled
@ConditionalOnProperty(prefix = "llm.open-answer.ai", name = "enabled", havingValue = "true")
public class OpenAnswerAiConfiguration {

  /** Lector JSON que administra Spring, para el veredicto del juez. */
  private final ObjectMapper mapper;

  /** @param mapperParam lector JSON que administra Spring */
  public OpenAnswerAiConfiguration(ObjectMapper mapperParam) {
    this.mapper = mapperParam;
  }

  /** @param embeddings vectorización por el AI Gateway
   * @param properties espera máxima de cada llamada
   * @return similitud por embeddings */
  @Bean
  OpenAnswerSimilarityPort openAnswerSimilarity(
      EmbeddingInvocationService embeddings, OpenAnswerAiProperties properties) {
    return new EmbeddingOpenAnswerSimilarity(embeddings, properties.timeout());
  }

  // Modelo juez con el modelo de la función evaluator, por el AI Gateway.
  /** @param configs modelo asignado por función
   * @param deployments despliegues de modelo
   * @param adapter puerto runtime del proveedor
   * @param executor decorador común del AI Gateway
   * @param properties espera máxima de cada llamada
   * @return el modelo juez */
  @Bean
  OpenAnswerJudgePort openAnswerJudge(
      FunctionModelConfigRepository configs,
      ModelDeploymentRepository deployments,
      ModelInvocationPort adapter,
      GatewayExecutor executor,
      OpenAnswerAiProperties properties) {
    return new GatewayOpenAnswerJudge(
        configs, deployments, adapter, executor, mapper, properties.timeout());
  }
}
