package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer.OpenAnswerCorrectionRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer.OpenAnswerCorrectionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.OpenAnswerGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionService;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Corrector de preguntas abiertas para Tema 04 (LLM-EP12-H01). Apagado salvo
 * {@code llm.open-answer.enabled=true}: sin la propiedad la ruta responde 404. */
@RestController
@OpenAnswerCorrectionEnabled
@RequestMapping("${app.api.private-path}/v1/courses/{courseCohortId}/open-answer-corrections")
public class OpenAnswerCorrectionController {

  /** Caso de uso de la corrección. */
  private final OpenAnswerCorrectionService service;

  /** Autorización del servicio que llama. */
  private final OpenAnswerGatewayAuthorization authorization;

  /** @param serviceParam caso de uso de la corrección
   * @param authorizationParam autorización del servicio que llama */
  public OpenAnswerCorrectionController(
      OpenAnswerCorrectionService serviceParam,
      OpenAnswerGatewayAuthorization authorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
  }

  /** Sugiere la corrección de una respuesta abierta.
   * @param courseCohortId cohorte de la pregunta
   * @param body pedido de corrección
   * @param key clave de idempotencia
   * @return la sugerencia, siempre para revisión del docente */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.evaluation.write",
      serviceScopes = {"llm.open-answer.grade"},
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping
  public OpenAnswerCorrectionResponse correct(
      @PathVariable UUID courseCohortId,
      @RequestBody OpenAnswerCorrectionRequest body,
      @RequestHeader("Idempotency-Key") UUID key) {
    CallerIdentity caller = authorization.require();
    return OpenAnswerCorrectionResponse.from(
        service.correct(body.toCommand(courseCohortId), key, caller));
  }
}
