package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.openanswer.OpenAnswerRubricCatalogResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.OpenAnswerGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.openanswer.OpenAnswerCorrectionEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.PredefinedRubrics;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Rúbricas predefinidas del corrector para el editor de preguntas (L4).
 * Apagado salvo {@code llm.open-answer.enabled=true}: sin la propiedad la
 * ruta responde 404. */
@RestController
@OpenAnswerCorrectionEnabled
@RequestMapping("${app.api.private-path}/v1/open-answer-rubrics")
public class OpenAnswerRubricController {

  /** Autorización del docente que llama. */
  private final OpenAnswerGatewayAuthorization authorization;

  /** @param authorizationParam autorización del docente que llama */
  public OpenAnswerRubricController(OpenAnswerGatewayAuthorization authorizationParam) {
    this.authorization = authorizationParam;
  }

  /** Lista la versión vigente de cada rúbrica predefinida.
   * @return el catálogo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping
  public OpenAnswerRubricCatalogResponse list() {
    authorization.requirePermittedUser();
    return OpenAnswerRubricCatalogResponse.from(PredefinedRubrics.all());
  }
}
