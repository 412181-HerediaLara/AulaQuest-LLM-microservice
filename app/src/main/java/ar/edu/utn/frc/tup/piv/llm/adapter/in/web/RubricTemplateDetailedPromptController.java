package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.RubricDetailedPromptController.DetailedPromptResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalDetailedPromptService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Prompt detallado aprobado de una plantilla institucional, para que el
 * admin lo vea al editarla. Misma respuesta que la del curso. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/admin/rubric-templates/{rubricVersionId}/detailed-prompt")
public class RubricTemplateDetailedPromptController {
  /** Scope de servicio que acepta el contrato de esta ruta. */
  private static final String SERVICE_SCOPE = "llm.rubric-template.manage";

  /** Mensaje de la plantilla ajena, inexistente o sin prompt aprobado. */
  private static final String NOT_FOUND = "La plantilla no existe o no tiene prompt aprobado";

  /** Lectura del prompt aprobado. */
  private final InstitutionalDetailedPromptService service;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;

  /** @param serviceParam lectura del prompt aprobado
   * @param authorizationParam identidad del llamador */
  public RubricTemplateDetailedPromptController(InstitutionalDetailedPromptService serviceParam,
      GoldenSetAuthorization authorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
  }

  /** @param rubricVersionId versión de plantilla institucional
   * @return el prompt aprobado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric-template.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public DetailedPromptResponse get(@PathVariable UUID rubricVersionId) {
    authorization.requirePermittedUserOrTemplateManager();
    return service.find(rubricVersionId).map(DetailedPromptResponse::from)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }
}
