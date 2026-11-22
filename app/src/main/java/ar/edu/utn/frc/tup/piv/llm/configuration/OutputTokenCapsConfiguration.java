package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.OutputTokenCaps;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Output-token caps of the model functions, read from the configuration. */
@Configuration
public class OutputTokenCapsConfiguration {

  // Un tope por función; el del copiloto es por turno. `//` y no Javadoc: el
  // límite de líneas de comentario no alcanza para un @param por tope.
  @Bean
  static OutputTokenCaps outputTokenCaps(
      @Value("${llm.evaluation.max-output-tokens:8192}") int evaluator,
      @Value("${llm.generator.max-output-tokens:8192}") int generator,
      @Value("${llm.authoring.max-output-tokens:8192}") int authoring,
      @Value("${llm.agent.max-output-tokens:1024}") int agent,
      @Value("${llm.inference.practical.max-output-tokens:${llm.evaluation.max-output-tokens:8192}}") int practical,
      @Value("${llm.calibration-copilot.max-output-tokens:2000}") int copilot) {
    return new OutputTokenCaps(evaluator, generator, authoring, agent, practical, copilot);
  }
}
