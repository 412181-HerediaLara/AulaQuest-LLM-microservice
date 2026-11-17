package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.CopilotReasoningEffort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.OutputTokenCaps;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Habilita la vinculación de propiedades tipadas para la configuración de
 * tiempo de corrida de proveedores LLM ({@link ProviderRuntimeProperties}) y
 * arma los topes de tokens de salida por función.
 */
@Configuration
@EnableConfigurationProperties(ProviderRuntimeProperties.class)
public class ProviderRuntimeConfiguration {

  /**
   * @param evaluator tope del evaluador
   * @param generator tope del generador
   * @param authoring tope de AUTHORING
   * @param agent tope del agente
   * @param copilot tope del copiloto de calibración
   * @return los topes de tokens de salida por función
   */
  @Bean
  public OutputTokenCaps outputTokenCaps(
      @Value("${llm.evaluation.max-output-tokens:2048}") int evaluator,
      @Value("${llm.generator.max-output-tokens:8192}") int generator,
      @Value("${llm.authoring.max-output-tokens:8192}") int authoring,
      @Value("${llm.agent.max-output-tokens:1024}") int agent,
      @Value("${llm.calibration-copilot.max-output-tokens:2000}") int copilot) {
    return new OutputTokenCaps(evaluator, generator, authoring, agent, copilot);
  }

  /**
   * @param effort esfuerzo pedido (none, low, medium, high) o vacío
   * @return el esfuerzo de razonamiento del copiloto, validado al arrancar
   */
  @Bean
  public CopilotReasoningEffort copilotReasoningEffort(
      @Value("${llm.calibration-copilot.reasoning-effort:none}") String effort) {
    return new CopilotReasoningEffort(effort);
  }
}
