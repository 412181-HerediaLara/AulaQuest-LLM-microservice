package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;

/**
 * Cantidad exacta de preguntas de un tipo, por dificultad.
 * @param type tipo de pregunta
 * @param easy preguntas fáciles
 * @param medium preguntas de dificultad media
 * @param hard preguntas difíciles
 * @param choices forma de cada pregunta de opción múltiple; vacía si no se pidió
 */
public record TypeDistribution(
    QuestionType type, int easy, int medium, int hard, List<ChoiceConfig> choices) {

  /** Copia defensiva de las formas. */
  public TypeDistribution {
    choices = copyOrEmpty(choices);
  }

  /**
   * Cantidades sin formas pedidas.
   *
   * @param typeParam tipo de pregunta
   * @param easyParam preguntas fáciles
   * @param mediumParam preguntas de dificultad media
   * @param hardParam preguntas difíciles
   */
  public TypeDistribution(QuestionType typeParam, int easyParam, int mediumParam, int hardParam) {
    this(typeParam, easyParam, mediumParam, hardParam, List.of());
  }

  private static List<ChoiceConfig> copyOrEmpty(List<ChoiceConfig> rows) {
    return rows == null ? List.of() : List.copyOf(rows);
  }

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
