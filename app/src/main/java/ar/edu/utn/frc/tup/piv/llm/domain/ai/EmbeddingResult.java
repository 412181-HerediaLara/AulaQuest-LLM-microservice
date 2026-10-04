package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Vector denso crudo del {@link EmbeddingPort}, antes de validar su dimensión.
 * @param vector vector denso; puede estar vacío si no se pudo vectorizar ese texto
 * @param provider proveedor que generó el vector
 * @param model modelo de embeddings usado */
public record EmbeddingResult(float[] vector, String provider, String model) {
  /** @return identificador del modelo que generó el vector,
   *     {@code "proveedor:modelo"}: el que se guarda por fragmento para no
   *     comparar vectores de modelos distintos (#3949) */
  public String modelKey() {
    return modelKey(provider, model);
  }

  /** @param provider clave del proveedor
   * @param model id del modelo en el proveedor
   * @return {@code "proveedor:modelo"} */
  public static String modelKey(String provider, String model) {
    return provider + ":" + model;
  }
}
