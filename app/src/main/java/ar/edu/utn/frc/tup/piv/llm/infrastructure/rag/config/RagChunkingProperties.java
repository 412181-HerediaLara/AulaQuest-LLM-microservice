package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Propiedades para el algoritmo de chunking (fragmentacion) de RAG. */
@ConfigurationProperties(prefix = "llm.rag.chunking")
public record RagChunkingProperties(Integer size, Integer overlap, Integer minSize) {

  public RagChunkingProperties {
    size = size != null ? size : 1000;
    overlap = overlap != null ? overlap : 200;
    minSize = minSize != null ? minSize : 100;

    if (size <= 0) {
      throw new IllegalArgumentException("size debe ser mayor a 0");
    }
    if (overlap < 0) {
      throw new IllegalArgumentException("overlap no puede ser negativo");
    }
    if (minSize < 0) {
      throw new IllegalArgumentException("minSize no puede ser negativo");
    }
    if (overlap >= size) {
      throw new IllegalArgumentException("overlap debe ser estrictamente menor a size");
    }
  }
}
