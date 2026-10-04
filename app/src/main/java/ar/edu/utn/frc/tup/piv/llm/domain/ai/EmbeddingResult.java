package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Vector denso crudo del {@link EmbeddingPort}, antes de validar su dimensión.
 * @param vector vector denso; puede estar vacío si no se pudo vectorizar ese texto
 * @param provider proveedor que generó el vector
 * @param model modelo de embeddings usado
 * @param inputTokens tokens de entrada que informó el proveedor para esta
 *     llamada (en un lote, el total va en el primer resultado); 0 si no informa */
public record EmbeddingResult(float[] vector, String provider, String model, int inputTokens) {
  /** Resultado sin conteo de tokens informado por el proveedor.
   * @param vector vector denso
   * @param provider proveedor que generó el vector
   * @param model modelo de embeddings usado */
  public EmbeddingResult(float[] vector, String provider, String model) {
    this(vector, provider, model, 0);
  }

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
