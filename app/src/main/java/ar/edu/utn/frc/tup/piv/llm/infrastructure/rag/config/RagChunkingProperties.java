package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Propiedades para el algoritmo de chunking (fragmentacion) de RAG.
 * @param size tamaño objetivo del fragmento, en caracteres
 * @param overlap solapamiento entre fragmentos consecutivos, en caracteres
 * @param minSize largo mínimo para conservar un fragmento, en caracteres */
@ConfigurationProperties(prefix = "llm.rag.chunking")
public record RagChunkingProperties(Integer size, Integer overlap, Integer minSize) {

  /** Tamaño objetivo por defecto, en caracteres. */
  private static final int DEFAULT_SIZE = 1000;
  /** Solapamiento por defecto entre fragmentos, en caracteres. */
  private static final int DEFAULT_OVERLAP = 200;
  /** Largo mínimo por defecto para conservar un fragmento, en caracteres. */
  private static final int DEFAULT_MIN_SIZE = 100;

  /** Aplica los valores por defecto y valida la coherencia entre los tres
   * parámetros: un solapamiento mayor o igual al tamaño no dejaría texto nuevo. */
  public RagChunkingProperties {
    size = size != null ? size : DEFAULT_SIZE;
    overlap = overlap != null ? overlap : DEFAULT_OVERLAP;
    minSize = minSize != null ? minSize : DEFAULT_MIN_SIZE;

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
