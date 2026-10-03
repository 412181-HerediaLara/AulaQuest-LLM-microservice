package ar.edu.utn.frc.tup.piv.llm.provider.onnx;

import java.util.List;

/** Motor de inferencia detrás del adapter: separa la lógica del proveedor
 * (modelo, prefijos, errores) de la carga del modelo ONNX, que necesita los
 * archivos reales. */
interface TextEmbedder {
  /** @param texts textos ya preparados (con prefijo si el modelo lo pide)
   * @return un vector por texto, en el mismo orden, y los tokens consumidos */
  Result embedAll(List<String> texts);

  /** @param vectors vectores densos, uno por texto
   * @param inputTokens tokens de entrada contados por el tokenizer */
  record Result(List<float[]> vectors, int inputTokens) {
    /** Copia defensivamente {@code vectors} a una lista inmutable. */
    public Result {
      vectors = List.copyOf(vectors);
    }
  }
}
