package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ExternalTemplateRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ExternalValidationRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.ProposalRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.GoldenSetAuthoringDtos.PromptPreviewRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.JobResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ErrorItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalTemplateResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.ExternalValidationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos.PromptPreviewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCasesAuthoringService;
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

/** Armado de casos de prueba nuevos para una rúbrica publicada del curso, con
 * la IA de la plataforma o una IA externa. La rúbrica sale de la ruta: el
 * docente no la reenvía. Se confirman con el endpoint de golden-set-confirmations.
 * Solo personas docentes del curso. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/courses/{courseId}/rubric-packs/{versionId}/golden-set-authoring")
public class CourseGoldenSetAuthoringController {
  /** Cabecera de idempotencia. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Trabajo ajeno o inexistente. */
  private static final String NOT_FOUND = "El pedido no existe";

  /** Casos de prueba de una rúbrica publicada. */
  private final GoldenCasesAuthoringService service;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso con escritura. */
  private final CourseAuthorization courseAuthorization;

  /** @param serviceParam casos de prueba de una rúbrica publicada
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam docente del curso */
  public CourseGoldenSetAuthoringController(GoldenCasesAuthoringService serviceParam,
      GoldenSetAuthorization authorizationParam, CourseAuthorization courseAuthorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param request casos a pedir, optativo
   * @return el user prompt por defecto, con la rúbrica cargada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/prompt-previews")
  public PromptPreviewResponse promptPreview(@PathVariable UUID courseId, @PathVariable UUID versionId,
      @RequestBody(required = false) PromptPreviewRequest request) {
    teacher(courseId);
    var preview = service.promptPreview(courseId, versionId, request == null ? null : request.caseCount());
    return new PromptPreviewResponse(preview.userPrompt(), preview.templateVersion(), preview.caseCount());
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param request user prompt aceptado y casos
   * @return instrucciones y plantilla JSON solo de casos para la IA externa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/external-templates")
  public ExternalTemplateResponse externalTemplate(@PathVariable UUID courseId, @PathVariable UUID versionId,
      @RequestBody ExternalTemplateRequest request) {
    teacher(courseId);
    var template = service.externalTemplate(courseId, versionId, request.userPrompt(), request.caseCount());
    return new ExternalTemplateResponse(template.schemaVersion(), template.instructionsText(),
        template.jsonTemplate());
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param request texto pegado
   * @return si es válido, sus errores con ruta y los casos normalizados */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rubric.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/external-validations")
  public ExternalValidationResponse externalValidation(@PathVariable UUID courseId, @PathVariable UUID versionId,
      @RequestBody ExternalValidationRequest request) {
    teacher(courseId);
    var result = service.externalValidation(courseId, versionId, request.pastedText());
    return new ExternalValidationResponse(result.valid(), result.errors().stream().map(ErrorItem::from).toList(),
        result.bundle());
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param idempotencyKey clave opcional
   * @param request user prompt, casos y enunciado optativo
   * @return 202 con la propuesta encolada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/proposals")
  public ResponseEntity<JobResponse> requestProposal(@PathVariable UUID courseId, @PathVariable UUID versionId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestBody ProposalRequest request) {
    CallerIdentity actor = teacher(courseId);
    var job = service.requestProposal(new GoldenCasesAuthoringService.ProposalRequest(courseId, versionId,
        request.userPrompt(), request.statement(), request.caseCount(), idempotencyKey), actor);
    var queued = service.findProposal(courseId, versionId, job.id(), actor)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(GoldenSetAuthoringDtos.response(queued));
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param proposalId propuesta
   * @return su estado y, si terminó, los casos propuestos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/proposals/{proposalId}")
  public JobResponse proposal(@PathVariable UUID courseId, @PathVariable UUID versionId,
      @PathVariable UUID proposalId) {
    return service.findProposal(courseId, versionId, proposalId, teacher(courseId))
        .map(GoldenSetAuthoringDtos::response)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }

  private CallerIdentity teacher(UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }
}
