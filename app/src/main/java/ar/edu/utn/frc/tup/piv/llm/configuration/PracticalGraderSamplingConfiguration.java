package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.PracticalGraderSampling;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Sampling of the practical grader: plain defaults, a blank value sends
 * nothing and an invalid one stops the startup. */
@Configuration
public class PracticalGraderSamplingConfiguration {

  /** @param temperature sampling temperature, or blank
   * @param seed sampling seed, or blank
   * @param reasoningEffort low, medium or high, or blank
   * @return the sampling the practical grader sends */
  @Bean
  PracticalGraderSampling practicalGraderSampling(
      @Value("${llm.inference.practical.temperature:0.1}") String temperature,
      @Value("${llm.inference.practical.seed:7}") String seed,
      @Value("${llm.inference.practical.reasoning-effort:medium}") String reasoningEffort) {
    return PracticalGraderSampling.parse(temperature, seed, reasoningEffort);
  }
}
