package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ExternalTemplateRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ExternalValidationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.PromptPreviewRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ProposalRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.JobResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalTemplateResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalValidationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.PromptPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCasesAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.PlatformAiBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalOwner;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Casos de prueba nuevos, con la IA de la plataforma o una IA externa, para
 * una plantilla institucional publicada: los mismos pasos que en el curso,
 * con el alcance de plataforma (dueño de trabajos y gasto de IA institucional).
 * La plantilla sale de la ruta. Se confirman con golden-set-confirmations.
 * Solo ADMIN; cada admin ve solo sus propuestas. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/admin/rubric-templates/{versionId}/golden-set-authoring")
public class AdminGoldenSetAuthoringController {
  /** Cabecera de idempotencia. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Trabajo ajeno o inexistente. */
  private static final String NOT_FOUND = "El pedido no existe";

  /** Casos de prueba de una rúbrica publicada. */
  private final GoldenCasesAuthoringService service;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Presupuesto de IA de la plataforma. */
  private final PlatformAiBudget budget;

  /** @param serviceParam casos de prueba de una rúbrica publicada
   * @param authorizationParam identidad del llamador
   * @param budgetParam presupuesto de IA de la plataforma */
  public AdminGoldenSetAuthoringController(GoldenCasesAuthoringService serviceParam,
      GoldenSetAuthorization authorizationParam, PlatformAiBudget budgetParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.budget = budgetParam;
  }

  /** @param versionId plantilla institucional publicada
   * @param request casos a pedir, optativo
   * @return el user prompt por defecto, con la plantilla cargada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/prompt-previews")
  public PromptPreviewResponse promptPreview(@PathVariable UUID versionId,
      @RequestBody(required = false) PromptPreviewRequest request) {
    authorization.requireHumanAdminOrInstitutionalManager();
    return GoldenSetAuthoringDtos.response(service.promptPreview(InstitutionalOwner.current(), versionId,
        request == null ? null : request.caseCount()));
  }

  /** @param versionId plantilla institucional publicada
   * @param request user prompt aceptado y casos
   * @return instrucciones y plantilla JSON solo de casos para la IA externa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/external-templates")
  public ExternalTemplateResponse externalTemplate(@PathVariable UUID versionId,
      @RequestBody ExternalTemplateRequest request) {
    authorization.requireHumanAdminOrInstitutionalManager();
    return GoldenSetAuthoringDtos.response(service.externalTemplate(InstitutionalOwner.current(), versionId,
        request.userPrompt(), request.caseCount()));
  }

  /** @param versionId plantilla institucional publicada
   * @param request texto pegado
   * @return si es válido, sus errores con ruta y los casos normalizados */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/external-validations")
  public ExternalValidationResponse externalValidation(@PathVariable UUID versionId,
      @RequestBody ExternalValidationRequest request) {
    authorization.requireHumanAdminOrInstitutionalManager();
    return GoldenSetAuthoringDtos.response(service.externalValidation(InstitutionalOwner.current(), versionId,
        request.pastedText()));
  }

  /** @param versionId plantilla institucional publicada
   * @param idempotencyKey clave opcional; repetirla no gasta presupuesto
   * @param request user prompt, casos y enunciado optativo
   * @return 202 con la propuesta encolada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/proposals")
  public ResponseEntity<JobResponse> requestProposal(@PathVariable UUID versionId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestBody ProposalRequest request) {
    CallerIdentity actor = authorization.requireHumanAdminOrInstitutionalManager();
    if (!service.isReplay(InstitutionalOwner.current(), idempotencyKey, actor)) {
      budget.requireRoom();
    }
    var job = service.requestProposal(new GoldenCasesAuthoringService.ProposalRequest(InstitutionalOwner.current(),
        versionId, request.userPrompt(), request.statement(), request.caseCount(), idempotencyKey), actor);
    var queued = service.findProposal(InstitutionalOwner.current(), versionId, job.id(), actor)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(GoldenSetAuthoringDtos.response(queued));
  }

  /** @param versionId plantilla institucional publicada
   * @param proposalId propuesta
   * @return su estado y, si terminó, los casos propuestos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AdminRubricAuthoringController.TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @GetMapping("/proposals/{proposalId}")
  public JobResponse proposal(@PathVariable UUID versionId, @PathVariable UUID proposalId) {
    CallerIdentity actor = authorization.requireHumanAdminOrInstitutionalManager();
    return service.findProposal(InstitutionalOwner.current(), versionId, proposalId, actor)
        .map(GoldenSetAuthoringDtos::response)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }
}
