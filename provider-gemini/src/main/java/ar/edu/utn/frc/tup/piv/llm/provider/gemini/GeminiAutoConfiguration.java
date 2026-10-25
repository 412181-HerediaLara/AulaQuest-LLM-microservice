package ar.edu.utn.frc.tup.piv.llm.provider.gemini;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Registra el adapter Gemini como bean en el classpath. */
@AutoConfiguration
public final class GeminiAutoConfiguration {
  /** Sin estado propio: solo el {@code @Bean} de abajo importa. */
  GeminiAutoConfiguration() {
    // constructor explícito, sin lógica
  }

  /** @param objectMapper serializador JSON del contexto
   * @param allowedModels modelos de chat habilitados por configuración
   * @return el adapter Gemini con su allowlist */
  @Bean
  GeminiProviderAdapter geminiProviderAdapter(ObjectMapper objectMapper,
      @Value("${llm.providers.gemini.allowed-models:gemini-3.5-flash-lite}") List<String> allowedModels) {
    return new GeminiProviderAdapter(objectMapper, null,
        GeminiModelCatalog.normalizeAllowed(allowedModels));
  }
}
