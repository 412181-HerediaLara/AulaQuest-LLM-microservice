package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation.AttemptEvaluationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.EvaluationReadAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.LearnerEvaluationQueryService;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** El alumno consulta la nota de su intento: transcripción, desglose y
 * justificación por dimensión (US #4423). */
@RestController
@RequestMapping("${app.api.private-path}/attempts")
public class AttemptEvaluationController {
  /** Mismo mensaje para un intento inexistente y uno ajeno (CA5). */
  static final String NOT_FOUND = "No hay una evaluación publicada para ese intento";

  /** Consulta de la nota del intento. */
  private final LearnerEvaluationQueryService evaluations;
  /** Validación del servicio, el scope y el alumno delegado. */
  private final EvaluationReadAuthorization authorization;

  /** @param evaluationsParam consulta de la nota del intento
   * @param authorizationParam validación de identidad del llamador */
  public AttemptEvaluationController(
      LearnerEvaluationQueryService evaluationsParam,
      EvaluationReadAuthorization authorizationParam) {
    this.evaluations = evaluationsParam;
    this.authorization = authorizationParam;
  }

  /** @param attemptId intento consultado
   * @return la nota del intento del alumno que consulta
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     401 sin alumno, 404 si no existe o es ajeno */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = "llm.my-evaluation.read", legacyRoles = {STUDENT_ROLE})
  @GetMapping("/{attemptId}/evaluation")
  public AttemptEvaluationResponse evaluation(@PathVariable UUID attemptId) {
    UUID learnerId = authorization.require().delegatedUserId();
    if (learnerId == null) {
      throw LlmErrorCode.LLM_DELEGATED_IDENTITY_INVALID.exceptionWithStatus(
          HttpStatus.UNAUTHORIZED, "Falta el alumno delegado");
    }
    return evaluations
        .findForLearner(attemptId, learnerId)
        .map(AttemptEvaluationResponse::from)
        .orElseThrow(
            () ->
                LlmErrorCode.LLM_EVALUATION_NOT_FOUND.exception(
                    NOT_FOUND, Map.of("attemptId", attemptId.toString())));
  }
}
