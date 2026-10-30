package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AttemptEvaluationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.DelegatedLearnerPermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.EvaluationReadAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.LearnerEvaluationQueryService;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El alumno consulta la nota de su intento: transcripción, desglose y
 * justificación por dimensión (US #4423). Ruta de servicio: la decide el
 * scope y el permiso del alumno delegado, no una anotación de persona. */
@RestController
@RequestMapping("${app.api.private-path}/attempts")
public class AttemptEvaluationController {
  /** Mismo mensaje para un intento inexistente y uno ajeno (CA5). */
  static final String NOT_FOUND = "No hay una evaluación publicada para ese intento";

  /** Consulta de la nota del intento. */
  private final LearnerEvaluationQueryService evaluations;
  /** Validación del servicio, el scope y el alumno delegado. */
  private final EvaluationReadAuthorization authorization;
  /** Permiso del alumno delegado en la organización de la nota. */
  private final DelegatedLearnerPermission learnerPermission;

  /** @param evaluationsParam consulta de la nota del intento
   * @param authorizationParam validación de identidad del llamador
   * @param learnerPermissionParam permiso del alumno delegado */
  public AttemptEvaluationController(
      LearnerEvaluationQueryService evaluationsParam,
      EvaluationReadAuthorization authorizationParam,
      DelegatedLearnerPermission learnerPermissionParam) {
    this.evaluations = evaluationsParam;
    this.authorization = authorizationParam;
    this.learnerPermission = learnerPermissionParam;
  }

  /** @param attemptId intento consultado
   * @return la nota del intento del alumno que consulta
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin alumno, 404 si no existe o es ajeno; 403 sin el permiso */
  @GetMapping("/{attemptId}/evaluation")
  public AttemptEvaluationResponse evaluation(@PathVariable UUID attemptId) {
    var caller = authorization.require();
    UUID learnerId = caller.delegatedUserId();
    if (learnerId == null) {
      throw LlmErrorCode.LLM_DELEGATED_IDENTITY_INVALID.exceptionWithStatus(
          HttpStatus.UNAUTHORIZED, "Falta el alumno delegado");
    }
    var owner = evaluations.ownerFor(attemptId, learnerId).orElseThrow(() -> notFound(attemptId));
    learnerPermission.require(
        caller, owner.organizationId(), DelegatedLearnerPermission.MY_EVALUATION_READ);
    return evaluations
        .findForLearner(attemptId, learnerId)
        .map(AttemptEvaluationResponse::from)
        .orElseThrow(() -> notFound(attemptId));
  }

  private static CodedException notFound(UUID attemptId) {
    return LlmErrorCode.LLM_EVALUATION_NOT_FOUND.exception(
        NOT_FOUND, Map.of("attemptId", attemptId.toString()));
  }
}
