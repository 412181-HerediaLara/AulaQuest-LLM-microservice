package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.List;

/** El puerto de vectorización que pide EP-09 (RAG): convertir texto en un
 * vector denso sin que la capa de aplicación conozca el proveedor concreto.
 * Separado de {@link ModelInvocationPort} porque este puerto no genera texto —
 * devuelve un vector, no tiene sentido forzarlo dentro de {@link
 * ModelInvocationResult}. Vive en `domain`, sin dependencias de Spring (regla
 * doc 37 §1). */
public interface EmbeddingPort {
  /** @param text texto a vectorizar
   * @return el vector denso resultante junto con el proveedor */
  EmbeddingResult embed(String text);

  /** @param texts textos a vectorizar
   * @return un vector por cada texto de entrada, en el mismo orden */
  List<EmbeddingResult> embedBatch(List<String> texts);

  /** @return el nombre del proveedor de embeddings configurado */
  String provider();

  /** @return el nombre del modelo de embeddings configurado */
  String model();
}
