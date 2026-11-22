package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.CopilotCourseRubric;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;

// Utilidades de ejecución de la tarea COPILOT_TURN. Se agrupan para que el
// constructor de CopilotTurnTask quede dentro del límite de parámetros.
/**
 * @param mapper serializador JSON
 * @param clock reloj del sistema
 * @param rubrics rúbrica que un desafío hereda del curso; nulo si no se
 * administra la herencia (tests de chat)
 */
public record CopilotTurnRuntime(ObjectMapper mapper, Clock clock, CopilotCourseRubric rubrics) {

  /**
   * Sin herencia de rúbrica.
   * @param mapperParam serializador JSON
   * @param clockParam reloj del sistema
   */
  public CopilotTurnRuntime(ObjectMapper mapperParam, Clock clockParam) {
    this(mapperParam, clockParam, null);
  }
}
