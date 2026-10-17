package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Prompt-safe details for one active evaluator skill.
 * @param skillKey stable skill identifier
 * @param name learner-facing skill name
 * @param systemInstruction sanitized instruction */
public record EvaluatorSkillDirective(String skillKey, String name, String systemInstruction) { }
