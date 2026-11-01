package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Cantidad exacta de preguntas de un tipo, por dificultad.
 * @param type tipo de pregunta
 * @param easy preguntas fáciles
 * @param medium preguntas de dificultad media
 * @param hard preguntas difíciles
 */
public record TypeDistribution(QuestionType type, int easy, int medium, int hard) {

  /**
   * Cantidad pedida en una dificultad.
   *
   * @param difficulty dificultad
   * @return preguntas de este tipo en esa dificultad
   */
  public int count(Difficulty difficulty) {
    return switch (difficulty) {
      case EASY -> easy;
      case MEDIUM -> medium;
      case HARD -> hard;
    };
  }

  /**
   * Total del tipo.
   *
   * @return la suma de sus dificultades
   */
  public int total() {
    return easy + medium + hard;
  }
}
