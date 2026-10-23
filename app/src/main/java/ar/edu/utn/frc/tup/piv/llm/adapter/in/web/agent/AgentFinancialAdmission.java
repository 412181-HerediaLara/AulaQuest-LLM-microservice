package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Identidad monetaria antes del replay; no modifica la admisión legacy. */
final class AgentFinancialAdmission {
  /** Orquestación funcional. */
  private final AgentMentionService service;
  /** Frontera M2M autenticada. */
  private final AgentGatewayAuthorization authorization;

  AgentFinancialAdmission(AgentMentionService serviceParam, AgentGatewayAuthorization authorizationParam) {
    service = serviceParam;
    authorization = authorizationParam;
  }

  CallerIdentity actor(AgentMentionService.Request request) {
    if (service == null || !service.requiresBudgetIdentity(request)) {
      return null;
    }
    if (authorization == null) {
      throw LlmErrorCode.UNAUTHENTICATED.exception("Falta identidad confiable");
    }
    try {
      return authorization.requireBudgetActor(UUID.fromString(request.studentId()));
    } catch (IllegalArgumentException invalid) {
      throw ProblemDetailsFactory.invalidFields(
          "student_id debe ser UUID",
          List.of(ProblemDetailsFactory.validationError("student_id", LlmErrorCode.VALIDATION_INVALID_FORMAT)),
          invalid);
    }
  }

  Optional<AgentMentionService.Response> stored(AgentMentionService.Request request, CallerIdentity actor) {
    if (service == null) {
      return Optional.empty();
    }
    return actor == null ? service.storedResult(request) : service.storedResult(request, actor);
  }
}
