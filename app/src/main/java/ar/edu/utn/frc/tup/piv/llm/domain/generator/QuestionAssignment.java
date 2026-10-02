package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Fragmento asignado a un lugar del plan.
 *
 * @param slot lugar del plan
 * @param fragment fragmento del que debe salir la pregunta
 */
public record QuestionAssignment(PlanSlot slot, SourceFragment fragment) { }
