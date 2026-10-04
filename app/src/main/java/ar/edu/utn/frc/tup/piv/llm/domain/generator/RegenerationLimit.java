package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Control inmutable del límite de regeneraciones automáticas por pregunta.
 *
 * @param used cantidad de regeneraciones consumidas hasta el momento (entre 0 y 3)
 */
public record RegenerationLimit(int used) {

  /** Tope máximo de regeneraciones automáticas permitidas por pregunta (D7, D16). */
  public static final int MAX_REGENERATIONS = 3;

  /**
   * Valida que la cantidad de regeneraciones se encuentre en el rango permitido.
   */
  public RegenerationLimit {
    if (used < 0 || used > MAX_REGENERATIONS) {
      throw new IllegalArgumentException(
          "Las regeneraciones utilizadas deben estar entre 0 y " + MAX_REGENERATIONS + ": " + used);
    }
  }

  /**
   * Crea un límite inicial con cero regeneraciones consumidas.
   *
   * @return límite inicial
   */
  public static RegenerationLimit initial() {
    return new RegenerationLimit(0);
  }

  /**
   * Crea un límite con una cantidad específica de regeneraciones consumidas.
   *
   * @param used cantidad consumida
   * @return límite configurado
   */
  public static RegenerationLimit of(int used) {
    return new RegenerationLimit(used);
  }

  /**
   * Indica si la pregunta aún dispone de regeneraciones disponibles.
   *
   * @return true si used es menor a MAX_REGENERATIONS
   */
  public boolean canRegenerate() {
    return used < MAX_REGENERATIONS;
  }

  /**
   * Retorna la cantidad de regeneraciones restantes disponibles.
   *
   * @return regeneraciones restantes (entre 0 y MAX_REGENERATIONS)
   */
  public int left() {
    return MAX_REGENERATIONS - used;
  }

  /**
   * Incrementa en uno el contador de regeneraciones consumidas.
   *
   * @return nuevo RegenerationLimit con el contador incrementado
   * @throws RegenerationLimitReachedException si ya se alcanzó el tope máximo
   */
  public RegenerationLimit increment() {
    if (!canRegenerate()) {
      throw new RegenerationLimitReachedException(MAX_REGENERATIONS);
    }
    return new RegenerationLimit(used + 1);
  }
}
