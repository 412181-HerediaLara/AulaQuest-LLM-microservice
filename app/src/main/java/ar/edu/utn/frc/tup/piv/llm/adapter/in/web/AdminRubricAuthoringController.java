package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ConfirmationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ConfirmationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ErrorItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalTemplateRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalTemplateResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalValidationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalValidationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.PromptPreviewRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.PromptPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringLockService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricBundleConfirmationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.UserPromptBuilder;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.InstitutionalOwner;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Armado de la plantilla institucional por el admin: los mismos pasos que el
 * del curso, sin curso. La confirmación publica plantilla y golden set,
 * configura el perfil institucional y lanza su corrida. Solo ADMIN. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/admin/rubric-authoring")
public class AdminRubricAuthoringController {
  /** Permiso de estas rutas. */
  static final String TEMPLATE_WRITE = "llm.rubric-template.write";
  /** Cabecera de idempotencia. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  /** Modo C. */
  private final ExternalBundleService external;
  /** Confirmación institucional. */
  private final InstitutionalAuthoringService confirmation;
  /** Bloqueo y límites del asistente, y casos por defecto. */
  private final AuthoringLockService locks;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Prefijo de las rutas privadas. */
  private final String privatePath;

  /** @param externalParam modo C
   * @param confirmationParam confirmación institucional
   * @param locksParam bloqueo, límites y casos por defecto
   * @param authorizationParam identidad del llamador
   * @param privatePathParam prefijo de las rutas privadas */
  public AdminRubricAuthoringController(ExternalBundleService externalParam,
      InstitutionalAuthoringService confirmationParam, AuthoringLockService locksParam,
      GoldenSetAuthorization authorizationParam, @Value("${app.api.private-path}") String privatePathParam) {
    this.external = externalParam;
    this.confirmation = confirmationParam;
    this.locks = locksParam;
    this.authorization = authorizationParam;
    this.privatePath = privatePathParam;
  }

  /** @param request dimensiones y casos
   * @return el user prompt para aceptar, editar o rechazar */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/prompt-previews")
  public PromptPreviewResponse promptPreview(@RequestBody PromptPreviewRequest request) {
    authorization.requireHumanAdminOrInstitutionalManager();
    var dimensions = RubricAuthoringDtos.drafts(request.dimensions());
    int cases = caseCount(request.caseCount());
    return new PromptPreviewResponse(UserPromptBuilder.build(dimensions, cases), UserPromptBuilder.TEMPLATE_VERSION,
        cases);
  }

  /** @param request dimensiones, user prompt aceptado y casos
   * @return instrucciones y plantilla JSON para la IA externa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/external-templates")
  public ExternalTemplateResponse externalTemplate(@RequestBody ExternalTemplateRequest request) {
    authorization.requireHumanAdminOrInstitutionalManager();
    var dimensions = RubricAuthoringDtos.drafts(request.dimensions());
    int cases = caseCount(request.caseCount());
    try {
      var template = external.template(dimensions, request.userPrompt(), cases);
      return new ExternalTemplateResponse(template.schemaVersion(), template.instructionsText(),
          template.jsonTemplate());
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
  }

  /** @param request dimensiones del pedido y texto pegado
   * @return si es válido, sus errores con ruta y el bundle normalizado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/external-validations")
  public ExternalValidationResponse externalValidation(@RequestBody ExternalValidationRequest request) {
    authorization.requireHumanAdminOrInstitutionalManager();
    var result = external.validate(request.pastedText(), RubricAuthoringDtos.drafts(request.dimensions()));
    return new ExternalValidationResponse(result.valid(), result.errors().stream().map(ErrorItem::from).toList(),
        result.bundle());
  }

  /** @param idempotencyKey clave obligatoria; repetirla devuelve lo mismo
   * @param requestId correlación del pedido
   * @param traceparent traza W3C
   * @param request origen, nombre, base, user prompt y bundle revisado
   * @return 201 con plantilla, golden set y corrida institucional */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = TEMPLATE_WRITE, legacyRoles = {ADMIN_ROLE})
  @PostMapping("/confirmations")
  public ResponseEntity<ConfirmationResponse> confirm(
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent,
      @RequestBody ConfirmationRequest request) {
    CallerIdentity actor = authorization.requireHumanAdminOrInstitutionalManager();
    if (idempotencyKey == null) {
      throw CatalogCodes.unprocessable("Falta la clave de idempotencia", IDEMPOTENCY_KEY,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var traced = new CallerIdentity(actor.serviceId(), actor.delegatedUserId(), requestId, traceparent, actor.user());
    try {
      var target = new RubricBundleConfirmationService.Target(request.rubricName(), request.baseRubricVersionId());
      var done = confirmation.confirmBundle(new RubricBundleConfirmationService.Confirmation(
          InstitutionalOwner.current(), request.origin(), target, request.userPrompt(), request.bundle(),
          idempotencyKey),
          request.deploymentId(), traced);
      String run = runLink(privatePath, done.calibrationRunId());
      return ResponseEntity.created(URI.create(run)).body(new ConfirmationResponse(done.rubricVersionId(),
          done.goldenSetVersionId(), done.calibrationRunId(), done.state(), Map.of("calibration_run", run)));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }

  /** @param privatePath prefijo de las rutas privadas
   * @param runId corrida institucional
   * @return su ruta de consulta */
  static String runLink(String privatePath, UUID runId) {
    return privatePath + "/admin/institutional-calibration/runs/" + runId;
  }

  private int caseCount(Integer requested) {
    try {
      return UserPromptBuilder.requireCaseCount(requested == null ? locks.properties().getDefaultCaseCount() : requested);
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
  }
}
