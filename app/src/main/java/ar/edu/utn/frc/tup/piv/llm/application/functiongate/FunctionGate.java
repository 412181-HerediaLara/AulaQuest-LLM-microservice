package ar.edu.utn.frc.tup.piv.llm.application.functiongate;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;

/** Side-effect-free admission decision for an AI function. */
public interface FunctionGate {
  enum Source { SYSTEM, TEACHER, STUDENT }
  enum Reason { ALLOWED, FUNCTION_DISABLED, FUNCTION_TEACHER_KEY_ONLY, MODERATOR_UNAVAILABLE, NO_MODEL_ASSIGNED }
  record Request(ModelFunction function, UUID organizationId, UUID courseCohortId, AiCallDomain domain, Source source) { }
  record Decision(Reason reason) {
    public boolean allowed() { return reason == Reason.ALLOWED; }
  }
  Decision inspect(Request request);
  default void require(Request request) {
    Decision decision = inspect(request);
    String function = request.function().name().toLowerCase(java.util.Locale.ROOT);
    switch (decision.reason()) {
      case FUNCTION_DISABLED -> throw FunctionGateException.disabled(function);
      case FUNCTION_TEACHER_KEY_ONLY -> throw FunctionGateException.teacherKeyOnly(function);
      case MODERATOR_UNAVAILABLE -> throw FunctionGateException.moderatorUnavailable(function);
      default -> { }
    }
  }
}
