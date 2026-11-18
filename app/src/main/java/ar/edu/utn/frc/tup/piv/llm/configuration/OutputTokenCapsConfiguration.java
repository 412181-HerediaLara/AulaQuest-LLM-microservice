package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.OutputTokenCaps;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Output-token caps of the model functions, read from the configuration. */
@Configuration
public class OutputTokenCapsConfiguration {

  /** @param evaluator EVALUATOR output-token cap
   * @param generator GENERATOR output-token cap
   * @param authoring AUTHORING output-token cap
   * @param agent AGENT output-token cap
   * @param practical PRACTICAL_GRADER output-token cap
   * @param copilot tope del copiloto de calibración, por turno
   * @return the caps of every function */
  @Bean
  OutputTokenCaps outputTokenCaps(
      @Value("${llm.evaluation.max-output-tokens:2048}") int evaluator,
      @Value("${llm.generator.max-output-tokens:8192}") int generator,
      @Value("${llm.authoring.max-output-tokens:8192}") int authoring,
      @Value("${llm.agent.max-output-tokens:1024}") int agent,
      @Value("${llm.inference.practical.max-output-tokens:${llm.evaluation.max-output-tokens:2048}}") int practical,
      @Value("${llm.calibration-copilot.max-output-tokens:2000}") int copilot) {
    return new OutputTokenCaps(evaluator, generator, authoring, agent, practical, copilot);
  }
}
