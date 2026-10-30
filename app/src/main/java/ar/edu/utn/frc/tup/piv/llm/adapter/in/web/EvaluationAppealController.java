package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AppealRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AppealResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AppealAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.DelegatedLearnerPermission;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAppealService;
import ar.edu.utn.frc.tup.piv.llm.application.service.LearnerEvaluationQueryService;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** El alumno apela la nota de su intento (US #4424). Ruta de servicio: la
 * decide el scope y el permiso del alumno delegado. */
@RestController
@RequestMapping("${app.api.private-path}/attempts")
public class EvaluationAppealController {
  /** Registro de apelaciones. */
  private final EvaluationAppealService appeals;
  /** Validación del servicio, el scope y el alumno delegado. */
  private final AppealAuthorization authorization;
  /** Dueño de la nota apelada. */
  private final LearnerEvaluationQueryService evaluations;
  /** Permiso del alumno delegado en la organización de la nota. */
  private final DelegatedLearnerPermission learnerPermission;

  /** @param appealsParam registro de apelaciones
   * @param authorizationParam validación de identidad del llamador
   * @param evaluationsParam dueño de la nota apelada
   * @param learnerPermissionParam permiso del alumno delegado */
  public EvaluationAppealController(
      EvaluationAppealService appealsParam,
      AppealAuthorization authorizationParam,
      LearnerEvaluationQueryService evaluationsParam,
      DelegatedLearnerPermission learnerPermissionParam) {
    this.appeals = appealsParam;
    this.authorization = authorizationParam;
    this.evaluations = evaluationsParam;
    this.learnerPermission = learnerPermissionParam;
  }

  /** @param attemptId intento apelado
   * @param request motivo de la apelación
   * @return la apelación abierta
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin alumno, 403 sin el permiso, 404 si no existe o es ajeno,
   *     409 si ya fue apelada, 422 si venció el plazo */
  @PostMapping("/{attemptId}/appeal")
  @ResponseStatus(HttpStatus.CREATED)
  public AppealResponse appeal(
      @PathVariable UUID attemptId, @RequestBody AppealRequest request) {
    var caller = authorization.require();
    UUID learnerId = caller.delegatedUserId();
    if (learnerId == null) {
      throw LlmErrorCode.LLM_DELEGATED_IDENTITY_INVALID.exceptionWithStatus(
          HttpStatus.UNAUTHORIZED, "Falta el alumno delegado");
    }
    var owner = evaluations.ownerFor(attemptId, learnerId).orElseThrow(() -> notFound(attemptId));
    learnerPermission.require(
        caller, owner.organizationId(), DelegatedLearnerPermission.EVALUATION_APPEAL);
    return AppealResponse.opened(appeals.submit(attemptId, learnerId, request.reason()));
  }

  private static CodedException notFound(UUID attemptId) {
    return LlmErrorCode.LLM_EVALUATION_NOT_FOUND.exception(
        EvaluationAppealService.NOT_FOUND, Map.of("attemptId", attemptId.toString()));
  }
}
