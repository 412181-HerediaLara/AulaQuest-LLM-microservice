package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

// Umbrales de similitud coseno del camino con IA. Son provisorios hasta
// calibrarlos con respuestas corregidas a mano por la cátedra (H02 · T2).
/** @param acceptAt similitud desde la cual se acepta
 * @param rejectBelow similitud debajo de la cual se rechaza */
public record SimilarityBands(double acceptAt, double rejectBelow) {

  /** Valida que los umbrales sean coherentes.
   * @throws IllegalArgumentException si no van de 0 a 1 con rechazo menor */
  public SimilarityBands {
    if (rejectBelow < 0 || acceptAt > 1 || rejectBelow >= acceptAt) {
      throw new IllegalArgumentException("Se requiere 0 <= rechazo < aceptación <= 1");
    }
  }

  /** Clasifica una similitud.
   * @param similarity similitud coseno de la respuesta con la referencia
   * @return la zona en la que cae */
  public SimilarityBand classify(double similarity) {
    if (similarity >= acceptAt) {
      return SimilarityBand.ACCEPT;
    }
    return similarity < rejectBelow ? SimilarityBand.REJECT : SimilarityBand.GRAY;
  }
}
