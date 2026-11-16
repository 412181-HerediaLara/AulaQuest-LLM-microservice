package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;

// Utilidades de ejecución de la tarea COPILOT_TURN. Se agrupan para que el
// constructor de CopilotTurnTask quede dentro del límite de parámetros.
/**
 * @param mapper serializador JSON
 * @param clock reloj del sistema
 */
public record CopilotTurnRuntime(ObjectMapper mapper, Clock clock) {
}
