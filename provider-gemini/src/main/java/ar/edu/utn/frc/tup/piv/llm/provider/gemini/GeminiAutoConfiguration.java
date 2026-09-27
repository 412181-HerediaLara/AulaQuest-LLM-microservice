package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Registra el adapter Gemini como bean en el classpath. */
@AutoConfiguration
public final class GeminiAutoConfiguration {
  /** Sin estado propio: solo el {@code @Bean} de abajo importa. */
  GeminiAutoConfiguration() {
    // constructor explícito, sin lógica
  }

  @Bean
  GeminiProviderAdapter geminiProviderAdapter(ObjectMapper objectMapper) {
    return new GeminiProviderAdapter(objectMapper);
  }
}
