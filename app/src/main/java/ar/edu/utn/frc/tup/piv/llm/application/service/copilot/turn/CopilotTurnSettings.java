package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotPromptLimits;

/**
 * Ajustes de la tarea {@code COPILOT_TURN} que no son dependencias: los topes del prompt y el tope de salida por
 * llamada. Se agrupan para que el constructor de {@link CopilotTurnTask} quede dentro del límite de parámetros.
 *
 * @param limits topes del prompt (historial, largo por turno, largo del borrador)
 * @param maxOutputTokens tope de tokens de salida por llamada
 */
public record CopilotTurnSettings(CopilotPromptLimits limits, int maxOutputTokens) {
}
