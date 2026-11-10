package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.AssistRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.JobResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAssistDtos.LockResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricAuthoringDtos;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationCandidateChoice;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationModelChoicesService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.DetailedPromptEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.RubricAssistService;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.UserPromptBuilder;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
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

/** Modo A del armado de rúbrica: validación previa barata, propuesta de
 * niveles y golden set (202 + consulta) y el estado del bloqueo. Solo
 * personas docentes del curso; cada una ve solo sus trabajos. */
@RestController
@DetailedPromptEnabled
@RequestMapping("${app.api.private-path}/courses/{courseId}/rubric-authoring")
public class CourseRubricAssistController {
  /** Cabecera de idempotencia. */
  private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  /** Trabajo ajeno o inexistente. */
  private static final String NOT_FOUND = "El pedido no existe";

  /** Modo A. */
  private final RubricAssistService service;
  /** Identidad del llamador. */
  private final GoldenSetAuthorization authorization;
  /** Docente del curso con escritura. */
  private final CourseAuthorization courseAuthorization;
  /** Lector de los resultados guardados. */
  private final ObjectMapper mapper;
  /** Modelos que el docente puede elegir, los mismos de la calibración. */
  private final CalibrationModelChoicesService models;

  /** @param serviceParam modo A
   * @param authorizationParam identidad del llamador
   * @param courseAuthorizationParam docente del curso
   * @param mapperParam lector JSON
   * @param modelsParam modelos elegibles del curso */
  public CourseRubricAssistController(RubricAssistService serviceParam, GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam, ObjectMapper mapperParam,
      CalibrationModelChoicesService modelsParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.mapper = mapperParam;
    this.models = modelsParam;
  }

  /** @param courseId curso
   * @param idempotencyKey clave opcional
   * @param request user prompt y dimensiones
   * @return 202 con la validación previa encolada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/preflights")
  public ResponseEntity<JobResponse> requestPreflight(@PathVariable UUID courseId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestBody AssistRequest request) {
    var actor = teacher(courseId);
    var job = service.requestPreflight(new RubricAssistService.Request(courseId, input(courseId, request),
        idempotencyKey), actor);
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(JobResponse.from(job, mapper));
  }

  /** @param courseId curso
   * @param preflightId validación previa
   * @return su estado y, si terminó, si alcanza y qué falta */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/preflights/{preflightId}")
  public JobResponse preflight(@PathVariable UUID courseId, @PathVariable UUID preflightId) {
    return read(courseId, AuthoringJobKind.RUBRIC_PREFLIGHT, preflightId);
  }

  /** @param courseId curso
   * @param idempotencyKey clave opcional
   * @param request user prompt, dimensiones, casos y validación previa
   * @return 202 con la propuesta encolada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @PostMapping("/proposals")
  public ResponseEntity<JobResponse> requestProposal(@PathVariable UUID courseId,
      @RequestHeader(value = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
      @RequestBody AssistRequest request) {
    var actor = teacher(courseId);
    if (request.preflightId() == null) {
      throw CatalogCodes.unprocessable("Falta la validación previa", "preflight_id",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    var job = service.requestProposal(new RubricAssistService.Request(courseId, input(courseId, request),
        idempotencyKey), request.preflightId(), actor);
    return ResponseEntity.status(HttpStatus.ACCEPTED).body(JobResponse.from(job, mapper));
  }

  /** @param courseId curso
   * @param proposalId propuesta
   * @return su estado y, si terminó, el bundle propuesto */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/proposals/{proposalId}")
  public JobResponse proposal(@PathVariable UUID courseId, @PathVariable UUID proposalId) {
    return read(courseId, AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, proposalId);
  }

  /** @param courseId curso
   * @return si la persona está bloqueada, hasta cuándo e intentos usados */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE})
  @GetMapping("/lock")
  public LockResponse lock(@PathVariable UUID courseId) {
    return RubricAssistDtos.lock(service.lock(courseId, teacher(courseId)));
  }

  private JobResponse read(UUID courseId, AuthoringJobKind kind, UUID id) {
    var actor = teacher(courseId);
    return service.find(courseId, kind, id, actor).map(job -> JobResponse.from(job, mapper))
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND));
  }

  private List<UUID> offered(UUID courseId) {
    return models.choices(courseId).items().stream().map(CalibrationModelChoicesService.Model::id).toList();
  }

  private CallerIdentity teacher(UUID courseId) {
    CallerIdentity actor = authorization.requirePermittedUser();
    courseAuthorization.requireCourseMutation(courseId, actor);
    return actor;
  }

  // El modelo tiene que estar entre los que el curso ofrece para calibrar.
  private RubricAuthoringInput input(UUID courseId, AssistRequest request) {
    var dimensions = RubricAuthoringDtos.drafts(request.dimensions());
    UUID deployment = CalibrationCandidateChoice.of(() -> offered(courseId), request.deploymentId()).orElse(null);
    try {
      int cases = UserPromptBuilder.requireCaseCount(
          request.caseCount() == null ? service.defaultCaseCount() : request.caseCount());
      return new RubricAuthoringInput(UserPromptBuilder.accepted(request.userPrompt()), dimensions, cases,
          deployment);
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
  }
}
