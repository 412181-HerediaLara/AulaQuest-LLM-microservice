package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Forma pedida para una pregunta de opción múltiple.
 * @param options cantidad de opciones
 * @param correct cantidad de opciones correctas
 */
public record ChoiceConfig(int options, int correct) {

  /** Menos opciones no dejan elegir. */
  private static final int MIN_OPTIONS = 2;
  /** Tope de opciones por pregunta. */
  private static final int MAX_OPTIONS = 6;

  /**
   * Si la forma es posible: entre 2 y 6 opciones, y siempre alguna incorrecta.
   *
   * @return true si se puede pedir
   */
  public boolean isValid() {
    return options >= MIN_OPTIONS && options <= MAX_OPTIONS && correct >= 1 && correct < options;
  }
}
