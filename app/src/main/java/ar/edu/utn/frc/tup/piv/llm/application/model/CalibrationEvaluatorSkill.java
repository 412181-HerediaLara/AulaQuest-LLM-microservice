package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Active evaluator skill data used to compose a calibration prompt.
 * @param skillKey unique skill key
 * @param name visible skill name
 * @param systemInstruction evaluator instructions
 */
public record CalibrationEvaluatorSkill(String skillKey, String name, String systemInstruction) { }
