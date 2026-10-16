package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/**
 * Distancia de edición (Levenshtein) entre dos palabras: cuántas inserciones,
 * borrados o sustituciones de una letra hacen falta para pasar de una a la
 * otra. Tolera typos ("persistensia" por "persistencia").
 */
public final class EditDistance {

  /** Hasta este largo no hay typos: "var" y "bar" son palabras distintas. */
  public static final int SHORT_WORD_LENGTH = 4;

  /** Hasta este largo se admite un typo; más larga, dos. */
  public static final int MEDIUM_WORD_LENGTH = 8;

  /** Typos que admite una palabra larga, antes del tope de la tolerancia. */
  private static final int LONG_WORD_TYPOS = 2;

  private EditDistance() { }

  /** Distancia de edición entre dos palabras.
   * @param left una palabra
   * @param right la otra
   * @return la cantidad mínima de ediciones de una letra */
  public static int between(String left, String right) {
    int[] previous = new int[right.length() + 1];
    int[] current = new int[right.length() + 1];
    for (int column = 0; column <= right.length(); column++) {
      previous[column] = column;
    }
    for (int row = 1; row <= left.length(); row++) {
      current[0] = row;
      for (int column = 1; column <= right.length(); column++) {
        int substitution = left.charAt(row - 1) == right.charAt(column - 1) ? 0 : 1;
        current[column] = Math.min(
            Math.min(current[column - 1] + 1, previous[column] + 1),
            previous[column - 1] + substitution);
      }
      int[] swap = previous;
      previous = current;
      current = swap;
    }
    return previous[right.length()];
  }

  /** Typos que admite un término según su largo, sin pasar el tope: 0 hasta
   * 4 letras, 1 hasta 8 y 2 desde 9.
   * @param term término clave normalizado
   * @param cap tope de la tolerancia
   * @return los typos admitidos */
  public static int allowedFor(String term, int cap) {
    int allowed;
    if (term.length() <= SHORT_WORD_LENGTH) {
      allowed = 0;
    } else if (term.length() <= MEDIUM_WORD_LENGTH) {
      allowed = 1;
    } else {
      allowed = LONG_WORD_TYPOS;
    }
    return Math.min(allowed, cap);
  }
}
