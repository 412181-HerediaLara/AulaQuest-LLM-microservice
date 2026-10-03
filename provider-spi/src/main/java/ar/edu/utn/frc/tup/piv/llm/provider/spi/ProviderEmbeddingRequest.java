package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.util.List;

/** Pedido de vectorización a un proveedor; el timeout lo aplica el AI Gateway
 * por fuera del adapter.
 * @param modelId modelo de embeddings del deployment resuelto
 * @param texts textos a vectorizar, en orden
 * @param inputType rol de los textos (consulta o documento) */
public record ProviderEmbeddingRequest(
    String modelId, List<String> texts, EmbeddingInputType inputType) {
  /** Copia defensivamente {@code texts} a una lista inmutable. */
  public ProviderEmbeddingRequest {
    texts = List.copyOf(texts);
  }
}
