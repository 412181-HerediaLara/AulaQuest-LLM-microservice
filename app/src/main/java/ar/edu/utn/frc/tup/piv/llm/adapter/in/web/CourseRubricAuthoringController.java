package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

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
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RubricAuthoringPermissions;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringLockService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricBundleConfirmationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.UserPromptBuilder;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidRubricBundleException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Armado simplificado de rúbrica del curso: user prompt sin IA, modo C (IA
 * externa) y la confirmación que publica todo y lanza la calibración. Solo
 * personas docentes del curso; un token de servicio no entra. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/courses/{courseId}/rubric-authoring")
public class CourseRubricAuthoringController {
  /** Cabecera de idempotencia. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  /** Modo C. */
  private final ExternalBundleService external;
  /** Confirmación. */
  private final RubricBundleConfirmationService confirmation;
  /** Bloqueo del modo A y casos por defecto. */
  private final AuthoringLockService locks;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso con escritura. */
  private final CourseAuthorization courseAuthorization;
  /** Códigos extra de la confirmación. */
  private final RubricAuthoringPermissions permissions;

  /** @param externalParam modo C
   * @param confirmationParam confirmación del bundle
   * @param locksParam bloqueo del modo A y límites
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam docente del curso
   * @param permissionsParam códigos extra de la confirmación */
  public CourseRubricAuthoringController(ExternalBundleService externalParam,
      RubricBundleConfirmationService confirmationParam, AuthoringLockService locksParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam,
      RubricAuthoringPermissions permissionsParam) {
    this.external = externalParam;
    this.confirmation = confirmationParam;
    this.locks = locksParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.permissions = permissionsParam;
  }

  /** @param courseId curso
   * @param request dimensiones y casos
   * @return el user prompt para aceptar, editar o rechazar */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/prompt-previews")
  public PromptPreviewResponse promptPreview(@PathVariable UUID courseId, @RequestBody PromptPreviewRequest request) {
    teacher(courseId);
    var dimensions = RubricAuthoringDtos.drafts(request.dimensions());
    int cases = caseCount(request.caseCount());
    return new PromptPreviewResponse(UserPromptBuilder.build(dimensions, cases), UserPromptBuilder.TEMPLATE_VERSION,
        cases);
  }

  /** @param courseId curso
   * @param request dimensiones, user prompt aceptado y casos
   * @return instrucciones y plantilla JSON para la IA externa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/external-templates")
  public ExternalTemplateResponse externalTemplate(@PathVariable UUID courseId,
      @RequestBody ExternalTemplateRequest request) {
    teacher(courseId);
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

  /** @param courseId curso
   * @param request dimensiones del pedido y texto pegado
   * @return si es válido, sus errores con ruta y el bundle normalizado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/external-validations")
  public ExternalValidationResponse externalValidation(@PathVariable UUID courseId,
      @RequestBody ExternalValidationRequest request) {
    teacher(courseId);
    var result = external.validate(request.pastedText(), RubricAuthoringDtos.drafts(request.dimensions()));
    return new ExternalValidationResponse(result.valid(), result.errors().stream().map(ErrorItem::from).toList(),
        result.bundle());
  }

  /** @param courseId curso
   * @param idempotencyKey clave obligatoria; repetirla devuelve lo mismo
   * @param requestId correlación del pedido
   * @param traceparent traza W3C
   * @param request origen, nombre, user prompt y bundle revisado
   * @return 201 con rúbrica, golden set y corrida */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/confirmations")
  public ResponseEntity<ConfirmationResponse> confirm(@PathVariable UUID courseId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestHeader(value = "X-Request-Id", required = false) String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent,
      @RequestBody ConfirmationRequest request) {
    CallerIdentity actor = teacher(courseId);
    permissions.requireRubricAndGoldenSetWrite();
    if (RubricAuthoringOrigin.AI_ASSISTED.name().equals(request.origin())) {
      locks.requireUnblocked(new AuthoringJob.Owner(courseId, actor.delegatedUserId()));
    }
    if (idempotencyKey == null) {
      throw CatalogCodes.unprocessable("Falta la clave de idempotencia", IDEMPOTENCY_KEY,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var traced = new CallerIdentity(actor.serviceId(), actor.delegatedUserId(), requestId, traceparent, actor.user());
    try {
      var done = confirmation.confirm(new RubricBundleConfirmationService.Confirmation(courseId, request.origin(),
          request.rubricName(), request.userPrompt(), request.bundle(), idempotencyKey), traced);
      String run = "/api/llm/courses/" + courseId + "/calibration-runs/" + done.calibrationRunId();
      return ResponseEntity.created(URI.create(run)).body(new ConfirmationResponse(done.rubricVersionId(),
          done.goldenSetVersionId(), done.calibrationRunId(), done.state(), Map.of("calibration_run", run)));
    } catch (InvalidRubricBundleException invalid) {
      throw RubricAuthoringDtos.coded(invalid);
    }
  }

  private CallerIdentity teacher(UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  private int caseCount(Integer requested) {
    try {
      return UserPromptBuilder.requireCaseCount(requested == null ? locks.properties().getDefaultCaseCount() : requested);
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
  }
}
