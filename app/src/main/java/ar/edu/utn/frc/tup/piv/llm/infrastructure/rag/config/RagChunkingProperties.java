package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Propiedades para el algoritmo de chunking (fragmentación) de RAG. */
@ConfigurationProperties(prefix = "llm.rag.chunking")
public record RagChunkingProperties(Integer size, Integer overlap, Integer minSize) {
  
  public RagChunkingProperties {
    if (size == null) {
      size = 1000;
    }
    if (overlap == null) {
      overlap = 200;
    }
    if (minSize == null) {
      minSize = 100;
    }
  }
}
