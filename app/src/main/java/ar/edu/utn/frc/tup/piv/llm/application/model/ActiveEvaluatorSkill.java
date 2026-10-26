package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Active skill data used to detect calibration changes.
 * @param skillKey clave de la skill activa
 * @param systemInstruction instrucción de sistema vigente */
public record ActiveEvaluatorSkill(String skillKey, String systemInstruction) { }
