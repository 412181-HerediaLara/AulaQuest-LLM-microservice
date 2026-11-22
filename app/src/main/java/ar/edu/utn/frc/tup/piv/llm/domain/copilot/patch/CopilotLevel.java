package ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch;

/**
 * Nivel de una dimensión del borrador del copiloto: bajo, medio o alto. Cada
 * nivel lleva la nota de referencia que pone el código; el modelo y el docente
 * no la mandan (si llega, se descarta). Las notas son las de la plantilla
 * institucional V13/V14, que es la que usa la publicación de la rúbrica.
 */
public enum CopilotLevel {

  /** Nivel bajo: nota de referencia {@link Scores#LOW}. */
  LOW("low", Scores.LOW),
  /** Nivel medio: nota de referencia {@link Scores#MEDIUM}. */
  MEDIUM("medium", Scores.MEDIUM),
  /** Nivel alto: nota de referencia {@link Scores#HIGH}. */
  HIGH("high", Scores.HIGH);

  /**
   * Clave JSON del nivel en el bundle v2 ({@code levels.low}, {@code
   * levels.medium}, {@code levels.high}).
   */
  private final String key;
  /** Nota de referencia del nivel. */
  private final int score;

  CopilotLevel(String name, int points) {
    this.key = name;
    this.score = points;
  }

  /** @return la clave del nivel en el JSON del bundle v2 */
  public String jsonKey() {
    return key;
  }

  /** @return la nota de referencia fija del nivel, entera de 0 a 100 */
  public int referenceScore() {
    return score;
  }

  /**
   * @return la ruta de foco de este nivel dentro de una dimensión, por ejemplo
   *     {@code levels.low}
   */
  public String focusField() {
    return "levels." + key;
  }

  /**
   * Notas de referencia fijas por nivel. Las pone el código, nunca el modelo ni
   * el docente: son las de la plantilla institucional V13/V14.
   */
  public static final class Scores {

    /** Nota de referencia del nivel bajo. */
    public static final int LOW = 25;
    /** Nota de referencia del nivel medio. */
    public static final int MEDIUM = 60;
    /** Nota de referencia del nivel alto. */
    public static final int HIGH = 90;

    private Scores() {
    }
  }
}
