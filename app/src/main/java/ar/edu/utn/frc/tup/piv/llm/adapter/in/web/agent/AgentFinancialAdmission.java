package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionService;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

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
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta identidad confiable");
    }
    try {
      return authorization.requireBudgetActor(UUID.fromString(request.studentId()));
    } catch (IllegalArgumentException invalid) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "student_id debe ser UUID", invalid);
    }
  }

  Optional<AgentMentionService.Response> stored(AgentMentionService.Request request, CallerIdentity actor) {
    if (service == null) {
      return Optional.empty();
    }
    return actor == null ? service.storedResult(request) : service.storedResult(request, actor);
  }
}
