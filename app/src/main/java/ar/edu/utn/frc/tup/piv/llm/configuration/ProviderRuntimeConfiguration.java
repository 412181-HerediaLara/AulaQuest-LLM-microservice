package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.CopilotReasoningEffort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EvaluationTeamSettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Habilita la vinculación de propiedades tipadas para la configuración de
 * tiempo de corrida de proveedores LLM ({@link ProviderRuntimeProperties}) y
 * arma el esfuerzo de razonamiento del copiloto. Los topes de tokens de salida
 * están en {@link OutputTokenCapsConfiguration}.
 */
@Configuration
@EnableConfigurationProperties(ProviderRuntimeProperties.class)
public class ProviderRuntimeConfiguration {

  /**
   * @param effort esfuerzo pedido (none, low, medium, high) o vacío
   * @return el esfuerzo de razonamiento del copiloto, validado al arrancar
   */
  @Bean
  public CopilotReasoningEffort copilotReasoningEffort(
      @Value("${llm.calibration-copilot.reasoning-effort:none}") String effort) {
    return new CopilotReasoningEffort(effort);
  }

  // Equipo de evaluación: modelo del stack, razonamiento y tope de B y
  // del árbitro. `//` y no Javadoc: hay un valor por propiedad.
  @Bean
  static EvaluationTeamSettings evaluationTeamSettings(
      @Value("${llm.evaluation-team.evaluator-b.model-id:}") String bModelId,
      @Value("${llm.evaluation-team.evaluator-b.reasoning-effort:}") String bEffort,
      @Value("${llm.evaluation-team.evaluator-b.max-output-tokens:8192}") int bMaxOutputTokens,
      @Value("${llm.evaluation-team.arbiter.model-id:}") String arbiterModelId,
      @Value("${llm.evaluation-team.arbiter.reasoning-effort:}") String arbiterEffort,
      @Value("${llm.evaluation-team.arbiter.max-output-tokens:2048}") int arbiterMaxOutputTokens) {
    return new EvaluationTeamSettings(blankToNull(bModelId), bEffort, bMaxOutputTokens,
        blankToNull(arbiterModelId), arbiterEffort, arbiterMaxOutputTokens);
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
