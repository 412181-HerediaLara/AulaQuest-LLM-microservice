package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.InstitutionalProfileResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.Profile;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.Run;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationCandidateChoice;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Administrative institutional evidence. Course APIs remain unchanged. */
@RestController
@RequestMapping("${app.api.private-path}/admin/institutional-calibration")
public class InstitutionalCalibrationController {
  /** Tope de corridas por página. */
  private static final int MAX_PAGE_SIZE = 100;
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.institutional-calibration.manage";

  /** Corridas y perfil de calibración a nivel plataforma (no por curso). */
  private final CalibrationRunRepository runs;

  /** Fuente del modelo candidato asignado para calibrar. */
  private final ProviderCredentialRepository deployments;

  /** Resolves the caller: reads rely on the permission, writes still need ADMIN. */
  private final GoldenSetAuthorization authorization;
  /** Rastro de la reasignación del evaluador que dejó cada corrida aprobada. */
  private final CalibrationAuditPort audit;
  /** Organización del admin: cada una tiene su perfil institucional. */
  private final OrganizationScopeContext organizations;

  /** @param runsParam repositorio de corridas de calibración institucional.
   * @param deploymentsParam repositorio del que se obtiene el modelo candidato
   * @param authorizationParam resolución de identidad y autorización
   * @param auditParam rastro de la reasignación del evaluador por corrida
   * @param organizationsParam organización del admin */
  public InstitutionalCalibrationController(
      CalibrationRunRepository runsParam,
      ProviderCredentialRepository deploymentsParam,
      GoldenSetAuthorization authorizationParam,
      CalibrationAuditPort auditParam,
      OrganizationScopeContext organizationsParam) {
    this.runs = runsParam;
    this.deployments = deploymentsParam;
    this.authorization = authorizationParam;
    this.audit = auditParam;
    this.organizations = organizationsParam;
  }

  /** Obtiene el perfil de calibración institucional configurado (rúbrica y
   * golden set vigentes).
   * @return el perfil configurado.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     si no hay perfil institucional (409) */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/profile")
  public InstitutionalProfileResponse profile() {
    authorization.requireInstitutionalReader();
    return toProfileResponse(
        runs.profile(organizations.organizationFilter())
            .orElseThrow(() -> LlmErrorCode.LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED.exception(
                "No hay perfil institucional configurado")));
  }

  /** Configura el perfil de calibración institucional (rúbrica y golden set a
   * usar).
   * @param request versión de rúbrica y de golden set a configurar.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration-admin.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/profile")
  public void configure(@RequestBody ProfileRequest request) {
    CallerIdentity actor = authorization.requirePermittedUserOrInstitutionalManager();
    runs.profile(organizations.organizationForWrite(), request.goldenSetVersionId(),
        request.rubricVersionId(), actor.delegatedUserId());
  }

  /** Lista las corridas de calibración institucional (a nivel plataforma).
   * Sin limit ni offset devuelve todas.
   * @param limit cantidad máxima de corridas (1..100), opcional.
   * @param offset corridas a saltear (&gt;= 0), opcional.
   * @return página con las corridas institucionales y el total. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/runs")
  public Page list(
      @RequestParam(required = false) Integer limit,
      @RequestParam(required = false) Long offset) {
    authorization.requireInstitutionalReader();
    validatePaging(limit, offset);
    UUID organization = organizations.organizationFilter();
    List<Run> found =
        limit == null && offset == null
            ? runs.listPlatform(organization)
            : runs.listPlatform(organization,
                limit == null ? Integer.MAX_VALUE : limit, offset == null ? 0 : offset);
    return new Page(toRunResponses(found), runs.countPlatform(organization), limit, offset);
  }

  /** @return ids de los candidatos de calibración vigentes */
  private List<UUID> candidateIds() {
    return deployments.deployments().stream().map(ProviderCredentialRepository.Deployment::id).toList();
  }

  private static void validatePaging(Integer limit, Long offset) {
    List<Map<String, Object>> errors = new ArrayList<>();
    if (limit != null && (limit < 1 || limit > MAX_PAGE_SIZE)) {
      errors.add(
          ProblemDetailsFactory.validationError(
              "limit", LlmErrorCode.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", MAX_PAGE_SIZE)));
    }
    if (offset != null && offset < 0) {
      errors.add(
          ProblemDetailsFactory.validationError(
              "offset", LlmErrorCode.VALIDATION_OUT_OF_RANGE, Map.of("min", 0)));
    }
    if (!errors.isEmpty()) {
      throw ProblemDetailsFactory.invalidFields("Paginación fuera de rango", errors);
    }
  }

  /** Encola una corrida institucional contra el perfil configurado y el modelo
   * elegido o, sin elección, el destino global (que no cambia).
   * @param key clave de idempotencia para evitar corridas duplicadas.
   * @param request modelo elegido; sin cuerpo usa el destino global.
   * @return 202 con la corrida; 409 sin perfil o modelo, 422 si no es candidato */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibration-admin.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/runs")
  public ResponseEntity<CalibrationRunResponse> create(
      @RequestHeader("Idempotency-Key") UUID key,
      @RequestBody(required = false) RunRequest request) {
    CallerIdentity actor = authorization.requirePermittedUserOrInstitutionalManager();
    var profile =
        runs.profile(organizations.organizationFilter())
            .orElseThrow(
                () ->
                    LlmErrorCode.LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED.exception(
                        "Configure el perfil institucional antes de calibrar"));
    UUID target =
        CalibrationCandidateChoice.of(this::candidateIds, request == null ? null : request.deploymentId())
            .or(() -> deployments.calibrationTarget().map(ProviderCredentialRepository.Deployment::id))
            .or(() -> deployments.activeCandidate().map(ProviderCredentialRepository.Deployment::id))
            .orElseThrow(
                () ->
                    LlmErrorCode.LLM_CALIBRATION_TARGET_NOT_SELECTED.exception(
                        "Seleccione un modelo candidato para calibrar"));
    Run run =
        runs.createPlatform(
            new CalibrationRunRepository.CalibrationTarget(
                profile.rubricVersionId(), profile.goldenSetVersionId(), target),
            key,
            actor.delegatedUserId());
    CalibrationCandidateChoice.requireSameModel(
        request == null ? null : request.deploymentId(), run.modelDeploymentId());
    return ResponseEntity.accepted().body(toRunResponse(run));
  }

  /** Cuerpo optativo del lanzamiento institucional.
   * @param deploymentId candidato elegido; null usa el destino global. */
  public record RunRequest(@JsonProperty("deployment_id") UUID deploymentId) { }

  /** Obtiene el detalle de una corrida de calibración institucional, con el
   * error por dimensión.
   * @param runId corrida institucional a consultar.
   * @return la corrida y sus errores por dimensión.
   * @throws ResourceNotFoundException si no existe o no es institucional */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/runs/{runId}")
  public RunDetail get(@PathVariable UUID runId) {
    authorization.requireInstitutionalReader();
    var run =
        runs.byId(runId)
            .filter(r -> "PLATFORM".equals(r.stage()))
            // La de otra organización responde el mismo 404 que la inexistente.
            .filter(r -> runs.organizationOfRun(r.id())
                .filter(organizations.organizationFilter()::equals).isPresent())
            .orElseThrow(() -> new ResourceNotFoundException("La corrida institucional no existe"));
    return new RunDetail(toRunResponse(run), runs.dimensionErrors(runId), promotionOf(run));
  }

  // Una corrida PASSED cuyo modelo no se pudo activar o asignar seguía
  // mostrándose
  // como aprobada sin más: el rastro de auditoría dice qué pasó con el
  // evaluador.
  // Se busca en toda corrida, porque una aprobada que después venció lo
  // conserva.
  private EvaluatorPromotionResponse promotionOf(Run run) {
    return audit.lastEvaluatorPromotion(run.id())
        .map(event -> new EvaluatorPromotionResponse(
            promotionState(event.metadata().action().action()),
            event.metadata().action().reasonCode(),
            event.metadata().evidence().occurredAt()))
        .orElse("PASSED".equals(run.state()) ? EvaluatorPromotionResponse.NONE : null);
  }

  private static String promotionState(String action) {
    return switch (action) {
      case "EVALUATOR_PROMOTED" -> "PROMOTED";
      case "EVALUATOR_ACTIVATED" -> "ACTIVATED";
      default -> "FAILED";
    };
  }

  private static CalibrationRunResponse toRunResponse(Run run) {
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

  private static List<CalibrationRunResponse> toRunResponses(List<Run> runs) {
    return runs.stream().map(InstitutionalCalibrationController::toRunResponse).toList();
  }

  private static InstitutionalProfileResponse toProfileResponse(Profile profile) {
    return new InstitutionalProfileResponse(
        profile.goldenSetVersionId(), profile.rubricVersionId(), profile.configuredAt());
  }

  /** @param goldenSetVersionId versión de golden set a usar como perfil
   * @param rubricVersionId versión de rúbrica a usar como perfil */
  public record ProfileRequest(
      @JsonProperty("golden_set_version_id") UUID goldenSetVersionId,
      @JsonProperty("rubric_version_id") UUID rubricVersionId) { }

  /** @param items corridas de la página pedida.
   * @param total corridas institucionales en total
   * @param limit límite pedido, o null si no se pidió
   * @param offset desplazamiento pedido, o null si no se pidió */
  public record Page(
      List<CalibrationRunResponse> items,
      long total,
      @JsonInclude(JsonInclude.Include.ALWAYS) Integer limit,
      @JsonInclude(JsonInclude.Include.ALWAYS) Long offset) { }

  /** @param run la corrida de calibración institucional.
   * @param dimensionErrors error de calibración por dimensión de rúbrica.
   * @param evaluatorPromotion qué pasó con el evaluador al aprobar; null si
   *     no aprobó ni dejó rastro */
  public record RunDetail(
      CalibrationRunResponse run,
      @JsonProperty("dimension_errors") Map<Dimension, BigDecimal> dimensionErrors,
      @JsonProperty("evaluator_promotion") @JsonInclude(JsonInclude.Include.ALWAYS)
          EvaluatorPromotionResponse evaluatorPromotion) { }

  /** @param state PROMOTED, ACTIVATED (activo, sin reasignar EVALUATOR), FAILED
   *     o NONE (aprobó pero no hay rastro)
   * @param reasonCode motivo de un fallo, o null
   * @param at cuándo quedó el rastro, o null */
  public record EvaluatorPromotionResponse(
      String state,
      @JsonProperty("reason_code") @JsonInclude(JsonInclude.Include.ALWAYS) String reasonCode,
      @JsonInclude(JsonInclude.Include.ALWAYS) Instant at) {
    /** La corrida aprobó pero no dejó rastro: promoción anterior a este registro. */
    static final EvaluatorPromotionResponse NONE = new EvaluatorPromotionResponse("NONE", null, null);
  }
}
