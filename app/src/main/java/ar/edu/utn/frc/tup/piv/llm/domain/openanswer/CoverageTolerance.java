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

  /** Lo menos que la aceptación ajustada al largo queda por encima del rechazo. */
  public static final double MIN_GAP = 0.05;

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

  // Registro 2026-11-19: con más de longFrom términos clave, la aceptación baja
  // en proporción (longFrom / terms), nunca debajo de minFactor de ella: en una
  // respuesta modelo larga no hace falta nombrar el 70 % de todo. El rechazo no
  // cambia (bajarlo subía respuestas negadas a parciales) y la aceptación
  // queda siempre al menos MIN_GAP por encima de él.
  /** @param terms términos clave que cuentan
   * @param longFrom desde cuántos términos empieza a bajar
   * @param minFactor lo menos que se exige, en proporción de la aceptación
   * @return los umbrales para ese largo; los mismos si no pasa de longFrom
   * @throws IllegalArgumentException si longFrom o minFactor no tienen sentido */
  public CoverageTolerance forTermCount(int terms, int longFrom, double minFactor) {
    if (longFrom < 1 || minFactor <= 0 || minFactor > 1) {
      throw new IllegalArgumentException("longFrom va desde 1 y minFactor de 0 (exclusivo) a 1");
    }
    if (terms <= longFrom) {
      return this;
    }
    double factor = Math.max(minFactor, (double) longFrom / terms);
    double accept = Math.min(acceptCoverage, Math.max(acceptCoverage * factor, rejectCoverage + MIN_GAP));
    return new CoverageTolerance(accept, rejectCoverage, maxEditDistance);
  }

  private static boolean isProportion(double value) {
    return value >= 0 && value <= 1;
  }
}
