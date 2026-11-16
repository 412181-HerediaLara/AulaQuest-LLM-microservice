package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

// Piezas de los casos del copiloto que usa el turno de chat: el ejecutor de
// los turnos de generación y ensayo (CopilotCaseRunner) y el encolador de la
// generación que pide el chat (CopilotCaseService).
/**
 * @param runner ejecutor de los turnos de generación y ensayo
 * @param service encolador de la generación que pide un turno de chat
 */
public record CopilotCases(CopilotCaseRunner runner, CopilotCaseService service) {
}
