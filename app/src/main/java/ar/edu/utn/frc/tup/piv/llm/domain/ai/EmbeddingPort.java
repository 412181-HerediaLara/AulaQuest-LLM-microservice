package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.List;

/** Puerto de vectorización EP-09 (RAG), aislado del proveedor concreto.
 * Separado del puerto de invocación de modelos porque devuelve vectores, no
 * texto. Vive en `domain`, sin dependencias de
 * Spring (regla doc 37 §1). */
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

  /** Vectoriza la pregunta del alumno con el despliegue que ya resolvió el AI
   * Gateway. Por defecto ignora el despliegue: sirve a adaptadores de un único
   * proveedor (el fake, dobles de prueba).
   * @param deployment despliegue asignado a la función embedding
   * @param text pregunta a vectorizar
   * @return el vector junto con el proveedor */
  default EmbeddingResult embedQuery(ModelDeploymentSummary deployment, String text) {
    return embed(text);
  }

  /** Vectoriza chunks del material con el despliegue que ya resolvió el AI
   * Gateway. Por defecto ignora el despliegue, igual que {@link #embedQuery}.
   * @param deployment despliegue asignado a la función embedding
   * @param texts chunks a vectorizar
   * @return un vector por chunk, en el mismo orden */
  default List<EmbeddingResult> embedDocuments(
      ModelDeploymentSummary deployment, List<String> texts) {
    return embedBatch(texts);
  }
}
