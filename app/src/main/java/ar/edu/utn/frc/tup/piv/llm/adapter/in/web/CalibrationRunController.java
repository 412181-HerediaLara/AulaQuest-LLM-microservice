package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.StabilityGroupResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationStatusAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationCandidateChoice;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.TeacherKeyCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationStabilityGroup;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorCalibrationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunManagementPort.StabilityGroupsQuery;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints de consulta y disparo de corridas de calibración del curso.
 */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/calibrations")
public class CalibrationRunController {
  /** Permiso de lectura de calibraciones. */
  private static final String CALIBRATIONS_READ = "llm.calibrations.read";
  /** Alcance de los clientes de servicio. */
  private static final String SERVICE_CALIBRATION_READ = "llm.calibration.read";

  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";
  /** Financiamiento de siempre: la organización paga la corrida. */
  private static final String ORGANIZATION_FUNDING = "ORGANIZATION";
  /** Largest stability history page. */
  private static final int MAX_STABILITY_PAGE_SIZE = 100;

  /**
   * Orquesta la creación y consulta de corridas de calibración.
   */
  private final CalibrationRunService service;

  /**
   * Resuelve la identidad del llamador a partir de las cabeceras.
   */
  private final GoldenSetAuthorization authorization;

  /**
   * Verifica que el llamador sea docente del curso.
   */
  private final CourseAuthorization courseAuthorization;
  /**
   * Central authorization policy used by current course-scoped flows.
   */
  private final CalibrationResourceAuthorization resourceAuthorization;

  /**
   * Fuente del modelo candidato asignado para calibrar.
   */
  private final ProviderCredentialRepository deployments;
  /**
   * Evaluador propio del curso, que se calibra antes que el global.
   */
  private final CourseEvaluatorCalibrationService courseEvaluators;
  /**
   * Lectura de servicio de Cursos (#158); nula la deshabilita.
   */
  private final CalibrationStatusAuthorization statusReaders;
  /**
   * Guarda de disponibilidad de IA por cohorte (#prob-curso-sin-ia-sin-llm).
   */
  private CourseAiGuard courseAiGuard;

  /** @param serviceParam servicio de corridas de calibración.
   * @param authorizationParam resolución de identidad del llamador.
   * @param courseAuthorizationParam autorización de rol docente sobre el curso.
   * @param deploymentsParam repositorio del que se obtiene el modelo */
  public CalibrationRunController(
      CalibrationRunService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      ProviderCredentialRepository deploymentsParam) {
    this(serviceParam, authorizationParam, courseAuthorizationParam, deploymentsParam, null);
  }

  /** Constructor with the shared calibration authorization policy.
   * @param serviceParam calibration runs service
   * @param authorizationParam caller identity resolver
   * @param courseAuthorizationParam compatibility course authorization
   * @param deploymentsParam candidate deployment repository
   * @param resourceAuthorizationParam centralized policy
   */
  public CalibrationRunController(
      CalibrationRunService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      ProviderCredentialRepository deploymentsParam,
      CalibrationResourceAuthorization resourceAuthorizationParam) {
    this(serviceParam, authorizationParam, courseAuthorizationParam, deploymentsParam,
        resourceAuthorizationParam, null);
  }

  /** @param serviceParam calibration runs service
   * @param authorizationParam caller identity resolver
   * @param courseAuthorizationParam compatibility course authorization
   * @param deploymentsParam candidate deployment repository
   * @param resourceAuthorizationParam centralized policy
   * @param courseEvaluatorsParam course evaluator (ADR-027, diseño §9.3) */
  public CalibrationRunController(
      CalibrationRunService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      ProviderCredentialRepository deploymentsParam,
      CalibrationResourceAuthorization resourceAuthorizationParam,
      CourseEvaluatorCalibrationService courseEvaluatorsParam) {
    this(serviceParam, authorizationParam, courseAuthorizationParam, deploymentsParam,
        resourceAuthorizationParam, courseEvaluatorsParam, null);
  }

  // Constructor de Spring: suma la lectura de servicio de Cursos (#158).
  @org.springframework.beans.factory.annotation.Autowired
  CalibrationRunController(
      CalibrationRunService serviceParam,
      GoldenSetAuthorization authorizationParam,
      CourseAuthorization courseAuthorizationParam,
      ProviderCredentialRepository deploymentsParam,
      CalibrationResourceAuthorization resourceAuthorizationParam,
      CourseEvaluatorCalibrationService courseEvaluatorsParam,
      CalibrationStatusAuthorization statusReadersParam) {
    this.statusReaders = statusReadersParam;
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courseAuthorization = courseAuthorizationParam;
    this.deployments = deploymentsParam;
    this.resourceAuthorization = resourceAuthorizationParam;
    this.courseEvaluators = courseEvaluatorsParam;
  }

  /**
   * Guarda de IA por curso (#prob-curso-sin-ia-sin-llm); sin ella no se
   * verifica.
   * @param courseAiGuardParam guarda de disponibilidad de IA por cohorte
   */
  @org.springframework.beans.factory.annotation.Autowired
  void setCourseAiGuard(CourseAiGuard courseAiGuardParam) {
    this.courseAiGuard = courseAiGuardParam;
  }

  /** Lista las corridas de calibración del curso.
   * @param courseId curso a consultar.
   * @return página con las corridas del curso. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATIONS_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_CALIBRATION_READ, SERVICE_SCOPE})
  @GetMapping
  public CalibrationPage list(@PathVariable UUID courseId) {
    authorize(courseId);
    return new CalibrationPage(toRunResponses(service.list(courseId)));
  }

  /** Lista los grupos de estabilidad de las corridas del curso.
   * @param courseId curso a consultar.
   * @return página con los grupos de estabilidad. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATIONS_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_CALIBRATION_READ, SERVICE_SCOPE})
  @GetMapping("/stability-groups")
  public StabilityPage groups(@PathVariable UUID courseId) {
    authorize(courseId);
    return new StabilityPage(toStabilityGroupResponses(service.stabilityGroups(courseId)));
  }

  /** @param courseId owning course
   * @param page zero-based page
   * @param size requested page size
   * @param runId optional run filter for opening one group
   * @return filtered stability history page */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATIONS_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_CALIBRATION_READ, SERVICE_SCOPE})
  @GetMapping("/stability-groups/page")
  public PagedStabilityGroups stabilityPage(@PathVariable UUID courseId,
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
      @RequestParam(name = "run_id", required = false) UUID runId) {
    authorize(courseId);
    if (page < 0 || size < 1 || size > MAX_STABILITY_PAGE_SIZE) {
      throw ProblemDetailsFactory.invalidFields("Paginación fuera de rango",
          ProblemDetailsFactory.pagingErrors(page, size, MAX_STABILITY_PAGE_SIZE));
    }
    var result = service.stabilityGroups(new StabilityGroupsQuery(courseId, page, size, runId));
    return new PagedStabilityGroups(toStabilityGroupResponses(result.items()), result.total(), page, size,
        result.hasRunning());
  }

  /** @param courseId curso propietario de la corrida.
   * @param request rúbrica y golden set a calibrar.
   * @param idempotencyKey clave de idempotencia para evitar corridas
   * @return 202 Accepted con la corrida encolada.
   * @throws IllegalStateException si el curso no tiene modelo candidato */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<CalibrationRunResponse> create(
      @PathVariable UUID courseId,
      @RequestBody Request request,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey) {
    var actor = authorizeMutation(courseId);
    if (courseAiGuard != null) {
      courseAiGuard.requireCalibration(courseId, AiCallDomain.PLATFORM);
    }
    // El modelo elegido manda; sin elección, lo que muestra "Modelos LLM": el
    // evaluador del curso, el evaluador en uso y, sin ninguno, el candidato.
    boolean teacherKey = TeacherKeyCalibration.FUNDING.equals(request.funding());
    if (request.funding() != null && !teacherKey && !ORGANIZATION_FUNDING.equals(request.funding())) {
      throw CatalogCodes.unprocessable("El financiamiento no es válido", "funding",
          CatalogCodes.VALIDATION_INVALID_VALUE, java.util.Map.of("allowed", List.of(ORGANIZATION_FUNDING,
              TeacherKeyCalibration.FUNDING)));
    }
    if (teacherKey) {
      var accepted = service.enqueue(
          new CalibrationRunService.EnqueueRequest(courseId, request.rubricVersionId(),
              request.goldenSetVersionId(), request.personalDeploymentId(), idempotencyKey, actor),
          new CalibrationRunService.TeacherFunding(actor.delegatedUserId(), request.acceptTermsVersion()));
      return ResponseEntity.accepted().body(toRunResponse(accepted));
    }
    UUID target =
        CalibrationCandidateChoice.of(() -> candidateIds(courseId), request.deploymentId())
            .or(() -> courseEvaluator(courseId))
            .or(() -> deployments.activeCandidate().map(ProviderCredentialRepository.Deployment::id))
            .or(() -> deployments.calibrationTarget().map(ProviderCredentialRepository.Deployment::id))
            .orElseThrow(
                () ->
                    new CalibrationConflictException("CALIBRATION_MODEL_NOT_SELECTED",
                        "El administrador debe seleccionar un modelo candidato para calibrar"));
    var run =
        service.enqueue(
            new CalibrationRunService.EnqueueRequest(
                courseId,
                request.rubricVersionId(),
                request.goldenSetVersionId(),
                target,
                idempotencyKey,
                actor));
    CalibrationCandidateChoice.requireSameModel(request.deploymentId(), run.modelDeploymentId());
    return ResponseEntity.accepted().body(toRunResponse(run));
  }

  /** Rejects cancellation without changing the current run state.
   * @param courseId course scope
   * @param runId run identifier
   * @param requestId request correlation
   * @param traceparent distributed trace correlation
   * @return RFC 7807 conflict response
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration.write",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{runId}/cancellation")
  public ResponseEntity<Void> cancel(
      @PathVariable UUID courseId,
      @PathVariable UUID runId,
      @RequestHeader("X-Request-Id") String requestId,
      @RequestHeader(value = "traceparent", required = false) String traceparent) {
    authorizeHumanMutation(courseId);
    service.get(courseId, runId);
    throw LlmErrorCode.CALIBRATION_CANCELLATION_UNSUPPORTED.exception(
        "CALIBRATION_CANCELLATION_UNSUPPORTED");
  }


  /** Obtiene una corrida de calibración puntual.
   * @param courseId curso propietario de la corrida.
   * @param runId corrida a consultar.
   * @return la corrida solicitada. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CALIBRATIONS_READ,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_CALIBRATION_READ, SERVICE_SCOPE})
  @GetMapping("/{runId}")
  public CalibrationRunResponse get(
      @PathVariable UUID courseId, @PathVariable UUID runId) {
    authorize(courseId);
    return toRunResponse(service.get(courseId, runId));
  }

  /** @param courseId curso
   * @return el evaluador que eligió el curso, si lo eligió */
  private Optional<UUID> courseEvaluator(UUID courseId) {
    return courseEvaluators == null ? Optional.empty() : courseEvaluators.courseEvaluator(courseId);
  }

  /** @param courseId curso
   * @return ids de los candidatos vigentes y el modelo propio del curso */
  private List<UUID> candidateIds(UUID courseId) {
    var ids = new java.util.ArrayList<>(
        deployments.deployments().stream().map(ProviderCredentialRepository.Deployment::id).toList());
    courseEvaluator(courseId).ifPresent(ids::add);
    return ids;
  }

  private CallerIdentity authorize(UUID courseId) {
    // Cursos lee corridas como servicio, sin docente delegado ni membresía
    // (#158).
    if (statusReaders != null && statusReaders.isCaller()) {
      return statusReaders.require();
    }
    var actor = authorization.requirePermittedUserOrService();
    if (resourceAuthorization != null) {
      resourceAuthorization.requireCourseTeacher(courseId, actor);
    } else {
      courseAuthorization.requireCourseTeacher(courseId, actor);
    }
    return actor;
  }

  private CallerIdentity authorizeMutation(UUID courseId) {
    var actor = authorization.requirePermittedUserOrService();
    if (resourceAuthorization != null) {
      resourceAuthorization.requireCourseMutation(courseId, actor);
    } else {
      courseAuthorization.requireCourseMutation(courseId, actor);
    }
    return actor;
  }

  private CallerIdentity authorizeHumanMutation(UUID courseId) {
    var actor = authorization.requirePermittedUser();
    if (resourceAuthorization != null) {
      resourceAuthorization.requireCourseMutation(courseId, actor);
    } else {
      courseAuthorization.requireCourseMutation(courseId, actor);
    }
    return actor;
  }

  static CalibrationRunResponse toRunResponse(CalibrationRunView run) {
    return new CalibrationRunResponse(
        run.id(),
        run.courseId(),
        run.stage(),
        run.state(),
        run.progress(),
        run.rubricVersionId(),
        run.goldenSetVersionId(),
        run.modelDeploymentId(),
        run.maeFinal(),
        run.maxIndividualError(),
        run.reason(),
        run.createdAt(),
        run.finishedAt(),
        run.failureCode(),
        run.failureDetail(),
        run.expirationReason());
  }

  private static List<CalibrationRunResponse> toRunResponses(List<CalibrationRunView> runs) {
    return runs.stream().map(CalibrationRunController::toRunResponse).toList();
  }

  private static StabilityGroupResponse toStabilityGroupResponse(CalibrationStabilityGroup group) {
    return new StabilityGroupResponse(
        group.id(),
        group.state(),
        group.maeSpread(),
        group.createdAt(),
        group.finishedAt(),
        toRunResponses(group.runs()));
  }

  private static List<StabilityGroupResponse> toStabilityGroupResponses(
      List<CalibrationStabilityGroup> groups) {
    return groups.stream().map(CalibrationRunController::toStabilityGroupResponse).toList();
  }

  /** @param rubricVersionId versión de rúbrica a calibrar.
   * @param goldenSetVersionId versión del golden set a calibrar.
   * @param deploymentId candidato elegido; null usa el que rige por defecto.
   * @param funding TEACHER_KEY: paga la key del docente; si no, la organización
   * @param personalDeploymentId modelo de la key del docente
   * @param acceptTermsVersion términos de uso de datos que acepta */
  public record Request(
      @JsonProperty("rubric_version_id") UUID rubricVersionId,
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty("deployment_id") UUID deploymentId,
      @JsonProperty("funding") String funding,
      @JsonProperty("personal_deployment_id") UUID personalDeploymentId,
      @JsonProperty("accept_terms_version") String acceptTermsVersion) {

    /** @param rubricParam versión de rúbrica a calibrar.
     * @param goldenSetParam versión del golden set a calibrar. */
    public Request(UUID rubricParam, UUID goldenSetParam) {
      this(rubricParam, goldenSetParam, null, null, null, null);
    }

    /** @param rubricParam versión de rúbrica a calibrar.
     * @param goldenSetParam versión del golden set a calibrar.
     * @param deploymentParam candidato elegido. */
    public Request(UUID rubricParam, UUID goldenSetParam, UUID deploymentParam) {
      this(rubricParam, goldenSetParam, deploymentParam, null, null, null);
    }
  }

  /**
   * @param items corridas del curso.
   */
  public record CalibrationPage(List<CalibrationRunResponse> items) { }

  /**
   * @param items grupos de estabilidad del curso.
   */
  public record StabilityPage(List<StabilityGroupResponse> items) { }

  /** @param items current page
   * @param total matching groups
   * @param page zero-based page
   * @param size requested page size
   * @param hasRunning whether any matching group is running */
  public record PagedStabilityGroups(List<StabilityGroupResponse> items, long total, int page, int size,
      @JsonProperty("has_running") boolean hasRunning) { }
}
