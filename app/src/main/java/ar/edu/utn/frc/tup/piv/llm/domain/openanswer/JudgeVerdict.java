package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

// Veredicto estructurado del modelo juez de la zona gris (LLM-EP12-H02).
/** @param correct si el juez considera correcta la respuesta
 * @param confidence confianza del juez, entre 0 y 1 */
public record JudgeVerdict(boolean correct, double confidence) {

  /** Exige una confianza entre 0 y 1.
   * @throws IllegalArgumentException si la confianza sale de rango */
  public JudgeVerdict {
    if (Double.isNaN(confidence) || confidence < 0 || confidence > 1) {
      throw new IllegalArgumentException("La confianza del juez va de 0 a 1");
    }
  }

  /** Indica si el juez está suficientemente seguro.
   * @param minConfidence confianza mínima exigida
   * @return {@code true} si alcanza la mínima */
  public boolean isConfident(double minConfidence) {
    return confidence >= minConfidence;
  }
}
