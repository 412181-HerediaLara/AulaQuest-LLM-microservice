package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Registers the Codex integration adapter when the module is on the classpath. */
@AutoConfiguration
public final class ChatGptCodexAutoConfiguration {
  /** Without its own state: only the bean below matters. */
  ChatGptCodexAutoConfiguration() {
    // constructor explícito, sin lógica
  }

  /** @param objectMapper JSON serializer of the context
   * @return the adapter of the Codex integration */
  @Bean
  ChatGptCodexProviderAdapter chatGptCodexProviderAdapter(ObjectMapper objectMapper) {
    return new ChatGptCodexProviderAdapter(objectMapper);
  }
}
