package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer.GatewayOpenAnswerJudge;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer.GatewayRubricSuggester;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerJudgePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OpenAnswerRubricSuggesterPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerAiProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Adaptadores del camino con IA del corrector (LLM-EP12-H02): solo existen
 * con el corrector y su camino con IA encendidos. */
@Configuration
@OpenAnswerCorrectionEnabled
@ConditionalOnProperty(prefix = "llm.open-answer.ai", name = "enabled", havingValue = "true")
public class OpenAnswerAiConfiguration {

  /** Lector JSON que administra Spring, para la evaluación con la rúbrica. */
  private final ObjectMapper mapper;

  /** Umbral del total redondeado con criterios (registro 2026-10-31). */
  private final BigDecimal criteriaThreshold;

  /** @param mapperParam lector JSON que administra Spring
   * @param thresholdParam umbral del total redondeado con criterios */
  public OpenAnswerAiConfiguration(ObjectMapper mapperParam,
      @Value("${llm.open-answer.ai.criteria.correct-threshold:0.6}") BigDecimal thresholdParam) {
    this.mapper = mapperParam;
    this.criteriaThreshold = thresholdParam;
  }

  // Evaluación con la rúbrica del docente con el modelo de open_answer_grader
  // (sin asignación propia, el de evaluator), por el AI Gateway.
  /** @param configs modelo asignado por función
   * @param deployments despliegues de modelo
   * @param adapter puerto runtime del proveedor
   * @param executor decorador común del AI Gateway
   * @param properties espera máxima de cada llamada
   * @return el modelo que evalúa con la rúbrica */
  @Bean
  OpenAnswerJudgePort openAnswerJudge(
      FunctionModelConfigRepository configs,
      ModelDeploymentRepository deployments,
      ModelInvocationPort adapter,
      GatewayExecutor executor,
      OpenAnswerAiProperties properties) {
    return new GatewayOpenAnswerJudge(configs, deployments, adapter, executor, mapper,
        new GatewayOpenAnswerJudge.Calls(properties.timeout(), criteriaThreshold));
  }

  // Asistente de rúbricas (L5) con el modelo y la cuota de generator, como
  // el asistente del evaluador del tutor, por el AI Gateway.
  /** @param configs modelo asignado por función
   * @param deployments despliegues de modelo
   * @param adapter puerto runtime del proveedor
   * @param executor decorador común del AI Gateway
   * @param properties espera máxima de cada llamada
   * @return el modelo que sugiere rúbricas */
  @Bean
  OpenAnswerRubricSuggesterPort openAnswerRubricSuggester(
      FunctionModelConfigRepository configs,
      ModelDeploymentRepository deployments,
      ModelInvocationPort adapter,
      GatewayExecutor executor,
      OpenAnswerAiProperties properties) {
    return new GatewayRubricSuggester(
        configs, deployments, adapter, executor, mapper, properties.timeout());
  }
}
