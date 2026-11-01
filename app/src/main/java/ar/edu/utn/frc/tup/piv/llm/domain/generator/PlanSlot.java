package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Lugar del parcial que ocupará una pregunta.
 *
 * @param type tipo de pregunta
 * @param difficulty dificultad
 * @param choice forma pedida de la opción múltiple; null usa la configurada
 */
public record PlanSlot(QuestionType type, Difficulty difficulty, ChoiceConfig choice) {

  /**
   * Lugar sin una forma pedida.
   *
   * @param typeParam tipo de pregunta
   * @param difficultyParam dificultad
   */
  public PlanSlot(QuestionType typeParam, Difficulty difficultyParam) {
    this(typeParam, difficultyParam, null);
  }
}
