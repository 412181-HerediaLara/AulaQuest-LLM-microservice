package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AppealRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AppealResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AppealAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAppealService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** El alumno apela la nota de su intento (US #4424). */
@RestController
@RequestMapping("${app.api.private-path}/attempts")
public class EvaluationAppealController {
  /** Registro de apelaciones. */
  private final EvaluationAppealService appeals;
  /** Validación del servicio, el scope y el alumno delegado. */
  private final AppealAuthorization authorization;

  /** @param appealsParam registro de apelaciones
   * @param authorizationParam validación de identidad del llamador */
  public EvaluationAppealController(
      EvaluationAppealService appealsParam, AppealAuthorization authorizationParam) {
    this.appeals = appealsParam;
    this.authorization = authorizationParam;
  }

  /** @param attemptId intento apelado
   * @param request motivo de la apelación
   * @return la apelación abierta
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin alumno, 404 si no existe o es ajeno, 409 si ya fue apelada,
   *     422 si venció el plazo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.evaluation.appeal", legacyRoles = {STUDENT_ROLE})
  @PostMapping("/{attemptId}/appeal")
  @ResponseStatus(HttpStatus.CREATED)
  public AppealResponse appeal(
      @PathVariable UUID attemptId, @RequestBody AppealRequest request) {
    UUID learnerId = authorization.require().delegatedUserId();
    if (learnerId == null) {
      throw LlmErrorCode.LLM_DELEGATED_IDENTITY_INVALID.exceptionWithStatus(
          HttpStatus.UNAUTHORIZED, "Falta el alumno delegado");
    }
    return AppealResponse.opened(appeals.submit(attemptId, learnerId, request.reason()));
  }
}
