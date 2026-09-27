package ar.edu.utn.frc.tup.piv.llm.provider.anthropic;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Registra el adapter Anthropic como bean en el classpath. */
@AutoConfiguration
public final class AnthropicAutoConfiguration {
  /** Sin estado propio: solo el {@code @Bean} de abajo importa. */
  AnthropicAutoConfiguration() {
    // constructor explícito, sin lógica
  }

  @Bean
  AnthropicProviderAdapter anthropicProviderAdapter(ObjectMapper objectMapper) {
    return new AnthropicProviderAdapter(objectMapper);
  }
}
