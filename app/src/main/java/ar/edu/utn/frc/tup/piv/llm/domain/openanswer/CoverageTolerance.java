package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

// Umbrales con los que se decide una corrección sin IA: el valor por defecto
// del curso o, si Tema 04 los manda, los de la pregunta.
/** @param acceptCoverage proporción desde la que se sugiere correcta
 * @param rejectCoverage proporción por debajo de la cual no hay cobertura
 * @param maxEditDistance tope de typos para aceptar un término */
public record CoverageTolerance(
    double acceptCoverage, double rejectCoverage, int maxEditDistance) {

  /** Tope de typos: más que esto acepta palabras distintas. */
  public static final int MAX_EDIT_DISTANCE_CAP = 3;

  /** Valida que los umbrales sean coherentes.
   * @throws IllegalArgumentException si una proporción sale de 0 a 1, el
   *     rechazo no queda debajo de la aceptación o la distancia sale de 0-3 */
  public CoverageTolerance {
    if (!isProportion(acceptCoverage) || !isProportion(rejectCoverage)) {
      throw new IllegalArgumentException("Los umbrales de cobertura van de 0 a 1");
    }
    if (rejectCoverage >= acceptCoverage) {
      throw new IllegalArgumentException(
          "El umbral de rechazo tiene que ser menor que el de aceptación");
    }
    if (maxEditDistance < 0 || maxEditDistance > MAX_EDIT_DISTANCE_CAP) {
      throw new IllegalArgumentException("La distancia de edición máxima va de 0 a 3");
    }
  }

  private static boolean isProportion(double value) {
    return value >= 0 && value <= 1;
  }
}
