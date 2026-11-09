package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalDetailedPromptService;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalRubricPort.PromptView;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Prompt de una plantilla institucional, para que el admin lo vea al
 * editarla: el aprobado o, si no lo tiene, el user prompt guardado. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/admin/rubric-templates/{rubricVersionId}/detailed-prompt")
public class RubricTemplateDetailedPromptController {
  /** Scope de servicio que acepta el contrato de esta ruta. */
  private static final String SERVICE_SCOPE = "llm.rubric-template.manage";

  /** Mensaje de la plantilla ajena, inexistente o sin prompt aprobado. */
  private static final String NOT_FOUND = "La plantilla no existe o no tiene prompt";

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
   * @return el prompt aprobado o el user prompt */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric-template.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public TemplatePromptResponse get(@PathVariable UUID rubricVersionId) {
    authorization.requirePermittedUserOrTemplateManager();
    return service.find(rubricVersionId).map(TemplatePromptResponse::from)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }

  /** @param rubricVersionId versión de plantilla
   * @param detailedPrompt texto a mostrar
   * @param source APPROVED si es el prompt aprobado, USER_PROMPT si es el guardado sin aprobación
   * @param origin GENERATED o EDITED, solo si está aprobado
   * @param approvedBy quién lo aprobó, o {@code null}
   * @param approvedAt cuándo se aprobó, solo si está aprobado */
  public record TemplatePromptResponse(
      @JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("detailed_prompt") String detailedPrompt,
      String source,
      String origin,
      @JsonProperty("approved_by_user_id") UUID approvedBy,
      @JsonProperty("approved_at") Instant approvedAt) {

    static TemplatePromptResponse from(PromptView view) {
      var approved = view.approved();
      if (approved == null) {
        return new TemplatePromptResponse(view.versionId(), view.text(), "USER_PROMPT", null, null, null);
      }
      return new TemplatePromptResponse(view.versionId(), view.text(), "APPROVED", approved.origin(),
          approved.approval().approvedBy(), approved.approval().approvedAt());
    }
  }
}
