package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/** Similitud coseno entre dos vectores de embeddings (LLM-EP12-H02). */
public final class VectorCosine {

  private VectorCosine() { }

  /** Coseno entre dos vectores de la misma dimensión, llevado a 0..1: un
   * coseno negativo cuenta como sin parecido.
   * @param left un vector
   * @param right el otro
   * @return la similitud; 0 si alguno es nulo o vacío
   * @throws IllegalArgumentException si las dimensiones no coinciden */
  public static double between(float[] left, float... right) {
    if (left == null || right == null || left.length == 0 || right.length == 0) {
      return 0;
    }
    if (left.length != right.length) {
      throw new IllegalArgumentException("Los vectores tienen dimensiones distintas");
    }
    double dot = 0;
    double leftNorm = 0;
    double rightNorm = 0;
    for (int index = 0; index < left.length; index++) {
      dot += left[index] * right[index];
      leftNorm += left[index] * left[index];
      rightNorm += right[index] * right[index];
    }
    if (leftNorm == 0 || rightNorm == 0) {
      return 0;
    }
    return Math.max(0, Math.min(1, dot / Math.sqrt(leftNorm * rightNorm)));
  }
}
