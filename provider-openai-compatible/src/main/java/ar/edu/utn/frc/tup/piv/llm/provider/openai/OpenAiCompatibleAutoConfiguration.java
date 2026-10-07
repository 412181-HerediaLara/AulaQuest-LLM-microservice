package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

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

  /** Registra el primer alias aislado para el laboratorio local de failover.
   * @param delegate adapter OpenAI-compatible reutilizado.
   * @return alias registrado bajo {@code demo-a}. */
  @Bean
  @Profile("demo")
  ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter demoAProviderAdapter(
      OpenAiCompatibleProviderAdapter delegate) {
    return new OpenAiCompatibleAliasProviderAdapter("demo-a", delegate);
  }

  /** Registra el segundo alias aislado para el laboratorio local de failover.
   * @param delegate adapter OpenAI-compatible reutilizado.
   * @return alias registrado bajo {@code demo-b}. */
  @Bean
  @Profile("demo")
  ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter demoBProviderAdapter(
      OpenAiCompatibleProviderAdapter delegate) {
    return new OpenAiCompatibleAliasProviderAdapter("demo-b", delegate);
  }

  /** Registra el tercer alias aislado para el laboratorio local de failover.
   * @param delegate adapter OpenAI-compatible reutilizado.
   * @return alias registrado bajo {@code demo-c}. */
  @Bean
  @Profile("demo")
  ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter demoCProviderAdapter(
      OpenAiCompatibleProviderAdapter delegate) {
    return new OpenAiCompatibleAliasProviderAdapter("demo-c", delegate);
  }
}
