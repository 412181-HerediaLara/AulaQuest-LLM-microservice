package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Lugar del parcial que ocupará una pregunta.
 *
 * @param type tipo de pregunta
 * @param difficulty dificultad
 */
public record PlanSlot(QuestionType type, Difficulty difficulty) { }
