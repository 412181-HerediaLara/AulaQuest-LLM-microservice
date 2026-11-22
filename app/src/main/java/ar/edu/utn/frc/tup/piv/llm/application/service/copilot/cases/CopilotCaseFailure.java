package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn.CopilotTurnTask;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;

/** Traduce la falla de un caso al código de error del turno. */
final class CopilotCaseFailure {

  private CopilotCaseFailure() {
  }

  // Mismos códigos que el turno de chat: presupuesto, curso sin IA, respuesta
  // inválida o proveedor.
  static String codeOf(RuntimeException e) {
    if (e instanceof BudgetExceededException
        || e instanceof ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException) {
      return CopilotTurnTask.QUOTA_EXCEEDED;
    }
    if (e instanceof CourseAiDisabledException) {
      return CopilotTurnTask.AI_DISABLED;
    }
    if (e instanceof InvalidAuthoringOutputException || e instanceof InvalidModelResponseException) {
      return CopilotTurnTask.INVALID_RESPONSE;
    }
    return CopilotTurnTask.PROVIDER_UNAVAILABLE;
  }
}
