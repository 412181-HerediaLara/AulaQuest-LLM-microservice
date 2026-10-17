package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import java.util.List;
import java.util.function.Supplier;

/** Política de generación de embeddings según la modalidad de indexado
 * (LLM-EP09-H10, CA2): en modo léxico no se invoca al proveedor. Aislada en su
 * propia clase para no sumar complejidad a los casos de uso de ingesta. */
final class RagEmbeddingPolicy {

  private RagEmbeddingPolicy() { }

  /** @param enabled si la modalidad genera embeddings
   * @param generator genera los embeddings por lotes
   * @return los embeddings, o {@code null} si no corresponde generarlos */
  static List<EmbeddingResult> whenEnabled(
      boolean enabled, Supplier<List<EmbeddingResult>> generator) {
    return enabled ? generator.get() : null;
  }
}
