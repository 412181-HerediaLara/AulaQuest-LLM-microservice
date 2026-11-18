package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.CopilotReasoningEffort;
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
}
