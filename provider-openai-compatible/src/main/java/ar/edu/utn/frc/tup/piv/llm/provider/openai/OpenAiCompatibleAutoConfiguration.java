package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Registra el adapter OpenAI-compatible como bean en el classpath. */
@AutoConfiguration
public final class OpenAiCompatibleAutoConfiguration {
  /** Sin estado propio: solo el {@code @Bean} de abajo importa. */
  OpenAiCompatibleAutoConfiguration() {
    // constructor explícito, sin lógica
  }

  @Bean
  OpenAiCompatibleProviderAdapter openAiCompatibleProviderAdapter(ObjectMapper objectMapper) {
    return new OpenAiCompatibleProviderAdapter(objectMapper);
  }
}
