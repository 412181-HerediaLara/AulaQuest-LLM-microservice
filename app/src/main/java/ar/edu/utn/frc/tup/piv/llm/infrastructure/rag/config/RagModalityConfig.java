package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModalitySelector;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Expone el selector de modalidad de recuperación del chat RAG gobernado por
 * configuración externa (LLM-EP09-H10, tarea T9). */
@Configuration
@EnableConfigurationProperties(RagModalityProperties.class)
public class RagModalityConfig {

  /** @param properties propiedades de modalidad de recuperación
   * @return el selector de modalidad vigente */
  @Bean
  public RagModalitySelector ragModalitySelector(RagModalityProperties properties) {
    return new RagModalitySelector() {
      @Override
      public RagModality selected() {
        return properties.resolvedModality();
      }

      @Override
      public boolean fallbackEnabled() {
        return properties.fallbackEnabledOrDefault();
      }
    };
  }
}
