package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricTemplateService;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Global academic configuration. Authorization is intentionally separate from
 * teacher endpoints. */
@RestController
@RequestMapping("${app.api.private-path}/admin/rubric-templates")
public class RubricTemplateController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.rubric-template.manage";


  /** Authorization code of these routes. */
  private static final String AUTHZ_PERMISSION_LLM_RUBRIC_TEMPLATE_WRITE = "llm.rubric-template.write";

  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_RUBRIC_WRITE = "llm.rubric.write";
  /** Plantillas institucionales de rúbrica. */
  private final RubricTemplateService templates;

  /** Resuelve la identidad del llamador y exige rol de gestor de plantillas. */
  private final GoldenSetAuthorization authorization;

  /** @param templatesParam servicio de plantillas de rúbrica.
   * @param authorizationParam resolución de identidad y autorización */
  public RubricTemplateController(
      RubricTemplateService templatesParam, GoldenSetAuthorization authorizationParam) {
    this.templates = templatesParam;
    this.authorization = authorizationParam;
  }

  /** Lista todas las plantillas de rúbrica, publicadas o no.
   * @return página con todas las plantillas. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric-template.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public TemplatePage list() {
    authorization.requirePermittedUserOrTemplateManager();
    return new TemplatePage(
        templates.list().stream().map(RubricVersionResponse::from).toList());
  }

  /** Obtiene una plantilla de rúbrica puntual.
   * @param id plantilla a consultar.
   * @return la plantilla solicitada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric-template.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{id}")
  public RubricVersionResponse get(
      @PathVariable UUID id) {
    authorization.requirePermittedUserOrTemplateManager();
    return RubricVersionResponse.from(templates.get(id));
  }

  /** Crea una nueva plantilla de rúbrica institucional.
   * @param input contenido de la plantilla.
   * @return 201 Created con la plantilla creada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_TEMPLATE_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<RubricVersionResponse> create(
      @RequestBody RubricInputRequest input) {
    var created = templates.create(input.toCommand(), authorization.requirePermittedUserOrTemplateManager());
    return ResponseEntity.created(URI.create("/api/llm/admin/rubric-templates/" + created.id()))
        .body(RubricVersionResponse.from(created));
  }

  /** Actualiza una plantilla de rúbrica en borrador, validando la revisión.
   * @param id plantilla a modificar.
   * @param revision revisión esperada (control de concurrencia optimista
   * @param input contenido actualizado de la plantilla.
   * @return la plantilla actualizada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_TEMPLATE_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PatchMapping("/{id}")
  public RubricVersionResponse update(
      @PathVariable UUID id,
      @RequestHeader("If-Match") long revision,
      @RequestBody RubricInputRequest input) {
    authorization.requirePermittedUserOrTemplateManager();
    return RubricVersionResponse.from(templates.update(id, revision, input.toCommand()));
  }

  /** Publica una plantilla de rúbrica como vigente.
   * @param id plantilla a publicar.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_TEMPLATE_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{id}/publish")
  public void publish(@PathVariable UUID id) {
    authorization.requirePermittedUserOrTemplateManager();
    templates.publish(id);
  }

  /** Crea una nueva versión de plantilla a partir de una publicada.
   * @param id plantilla publicada de la que se parte.
   * @return 201 Created con la nueva versión. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_TEMPLATE_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{id}/next-version")
  public ResponseEntity<RubricVersionResponse> next(
      @PathVariable UUID id) {
    var created = templates.next(id, authorization.requirePermittedUserOrTemplateManager());
    return ResponseEntity.created(URI.create("/api/llm/admin/rubric-templates/" + created.id()))
        .body(RubricVersionResponse.from(created));
  }

  /** Da de baja una plantilla, aunque esté publicada: deja de listarse.
   * @param id versión de la plantilla.
   * @return 204, o 409 si la usa el perfil institucional o una corrida en curso. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_RUBRIC_TEMPLATE_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/{id}")
  public ResponseEntity<Void> retire(@PathVariable UUID id) {
    templates.retire(id, authorization.requirePermittedUserOrTemplateManager());
    return ResponseEntity.noContent().build();
  }

  /** @param items plantillas de rúbrica. */
  public record TemplatePage(List<RubricVersionResponse> items) { }
}
