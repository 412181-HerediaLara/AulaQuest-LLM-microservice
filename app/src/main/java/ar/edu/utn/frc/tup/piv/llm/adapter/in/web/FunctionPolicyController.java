package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.CourseFunctionPolicyAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.CourseFunctionPolicyBulkAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.Dependent;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.Impact;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.PolicyView;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingFallback;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Política de disponibilidad de cada función de IA de la organización del
 * request (ADR-032): modo, respaldo, cambio programado, impacto e historial.
 * Solo mapea; las reglas viven en {@link FunctionPolicyAdminService}.
 */
@RestController
@RequestMapping("${app.api.private-path}/function-policies")
public class FunctionPolicyController {
  /** Nombre JSON del respaldo con la key de la organización. */
  private static final String FALLBACK_TO_ORGANIZATION = "fallback_to_organization";
  /** Nombre JSON del período del tope de respaldo. */
  private static final String FALLBACK_CAP_PERIOD = "fallback_cap_period";
  /** Nombre JSON del tope de respaldo. */
  private static final String FALLBACK_CAP_USD = "fallback_cap_usd";
  /** Nombre JSON del plazo de retención. */
  private static final String AI_HOLD_HOURS = "ai_hold_hours";
  /** JSON field for requested effective time. */
  private static final String EFFECTIVE_AT = "effective_at";
  /** JSON field for acknowledging dependent functions. */
  private static final String ACKNOWLEDGE_DEPENDENTS = "acknowledge_dependents";
  /** Respaldo del cambio programado (4.132.0); nulo si mantiene el vigente. */
  private static final String PENDING_FALLBACK_TO_ORGANIZATION = "pending_fallback_to_organization";
  /** Tope del respaldo programado. */
  private static final String PENDING_FALLBACK_CAP_USD = "pending_fallback_cap_usd";
  /** Período del tope programado. */
  private static final String PENDING_FALLBACK_CAP_PERIOD = "pending_fallback_cap_period";
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.model-assignment.manage";
  /** Permiso de lectura del catálogo. */
  private static final String READ = "llm.catalog.read";
  /** Permiso de escritura del catálogo. */
  private static final String WRITE = "llm.catalog.write";

  /** Casos de uso de la política. */
  private final FunctionPolicyAdminService service;
  /** Casos de uso de excepciones por curso. */
  private final CourseFunctionPolicyAdminService courseService;
  /** Bulk course exception operations. */
  private final CourseFunctionPolicyBulkAdminService bulkCourseService;
  /** Organización del request. */
  private final OrganizationScopeContext organizations;
  /** Identificador del servicio administrativo confiable. */
  private final String trustedService;
  /** Scope de autorización requerido. */
  private final String requiredScope;
  /** Servicios que pueden delegar el rol ADMIN. */
  private final Set<String> adminDelegatingServices;

  /** @param dependenciesParam policy services and organization scope
   * @param trustedServiceParam trusted service
   * @param requiredScopeParam required scope
   * @param adminDelegatingServicesParam delegated admin services */
  public FunctionPolicyController(FunctionPolicyControllerDependencies dependenciesParam,
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.model-assignment-required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.admin-delegating-services:}") String adminDelegatingServicesParam) {
    this.service = dependenciesParam.policies();
    this.courseService = dependenciesParam.coursePolicies();
    this.bulkCourseService = dependenciesParam.bulkCoursePolicies();
    this.organizations = dependenciesParam.organizations();
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.adminDelegatingServices = GatewayIdentitySupport.parseServices(adminDelegatingServicesParam);
  }

  /** @return una política por función; las sin fila, con el default */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public PolicyList list() {
    authorize();
    return new PolicyList(service.list(organizations.organizationFilter()).stream()
        .map(FunctionPolicyController::toResponse).toList());
  }

  /**
   * @param function función (admite minúsculas)
   * @param body cambio pedido
   * @param ifMatch versión leída; sin ella se usa la vigente
   * @return la política resultante
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/{function}")
  public PolicyResponse change(@PathVariable String function, @RequestBody ChangeRequest body,
      @RequestHeader(value = "If-Match", required = false) Integer ifMatch) {
    CallerIdentity actor = authorize();
    ModelFunction parsed = parse(function);
    return toResponse(service.change(organizations.organizationFilter(), parsed, body.toCommand(),
        actor.delegatedUserId(), ifMatch));
  }

  /**
   * @param function función (admite minúsculas)
   * @param mode modo a simular
   * @return el impacto de cambiar la función a ese modo
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/impact")
  public ImpactResponse impact(@PathVariable String function, @RequestParam String mode) {
    authorize();
    return toResponse(service.impact(organizations.organizationFilter(), parse(function), parseMode(mode)));
  }

  /**
   * @param function función (admite minúsculas)
   * @param reason motivo de la cancelación, opcional
   * @return la política sin cambio programado
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/{function}/pending")
  public PolicyResponse cancelPending(@PathVariable String function,
      @RequestParam(required = false) String reason) {
    CallerIdentity actor = authorize();
    return toResponse(service.cancelPending(organizations.organizationFilter(), parse(function),
        actor.delegatedUserId(), reason));
  }

  /**
   * @param function función (admite minúsculas)
   * @return el historial, del más nuevo al más viejo
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/history")
  public HistoryList history(@PathVariable String function) {
    authorize();
    return new HistoryList(service.history(organizations.organizationFilter(), parse(function)).stream()
        .map(FunctionPolicyController::toResponse).toList());
  }

  /** @param function función (admite minúsculas)
   * @return excepciones activas de la organización */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/courses")
  public CoursePolicyList coursePolicies(@PathVariable String function) {
    authorize();
    UUID organizationId = organizations.organizationFilter();
    return new CoursePolicyList(courseService.list(organizationId, parse(function)).stream()
        .map(FunctionPolicyController::toCourseResponse).toList());
  }

  /** Aplica una política común a todos los cursos del lote.
   * @param function función
   * @param body lote
   * @return excepciones resultantes */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/{function}/courses")
  public CoursePolicyList changeCourses(@PathVariable String function, @RequestBody BulkChangeRequest body) {
    CallerIdentity actor = authorize();
    bulkCourseService.validateIds(body.courseIds());
    return new CoursePolicyList(bulkCourseService.change(new CourseFunctionPolicyAdminService.BulkChange(
        organizations.organizationFilter(), body.courseIds(), parse(function), body.toCommand(), body.versions(),
        actor.delegatedUserId())).stream().map(FunctionPolicyController::toCourseResponse).toList());
  }

  /** Programa o aplica bajas lógicas a todas las excepciones del lote.
   * @param function función
   * @param body lote de bajas
   * @return excepciones resultantes */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{function}/courses/removals")
  public CoursePolicyList removeCourses(@PathVariable String function, @RequestBody BulkRemovalRequest body) {
    CallerIdentity actor = authorize();
    bulkCourseService.validateIds(body.courseIds());
    return new CoursePolicyList(bulkCourseService.remove(new CourseFunctionPolicyAdminService.BulkRemoval(
        organizations.organizationFilter(), body.courseIds(), parse(function), body.reason(), body.effectiveAt(),
        body.versions(), Boolean.TRUE.equals(body.acknowledgeDependents()), actor.delegatedUserId())).stream()
        .map(FunctionPolicyController::toCourseResponse).toList());
  }

  /** Calcula impacto agregado con desglose por curso.
   * @param function función
   * @param body lote y modo
   * @return impacto */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{function}/courses/impact")
  public BulkImpactResponse bulkCourseImpact(@PathVariable String function, @RequestBody BulkImpactRequest body) {
    authorize();
    bulkCourseService.validateIds(body.courseIds());
    var impact = bulkCourseService.impact(organizations.organizationFilter(), body.courseIds(), parse(function),
        parseMode(body.mode()));
    return new BulkImpactResponse(toResponse(impact.total()), impact.perCourse().stream()
        .map(item -> new CourseImpactResponse(item.courseId(), toResponse(item.impact()))).toList());
  }

  /** @param function función (admite minúsculas)
   * @param courseId cohorte
   * @return excepción activa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/courses/{courseId}")
  public CoursePolicyResponse coursePolicy(@PathVariable String function, @PathVariable UUID courseId) {
    authorize();
    return toCourseResponse(courseService.get(organizations.organizationFilter(), courseId, parse(function)));
  }

  /** @param function función (admite minúsculas)
   * @param courseId cohorte
   * @param body cambio solicitado
   * @param ifMatch versión esperada
   * @return excepción resultante */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/{function}/courses/{courseId}")
  public CoursePolicyResponse changeCourse(@PathVariable String function, @PathVariable UUID courseId,
      @RequestBody ChangeRequest body, @RequestHeader(value = "If-Match", required = false) Integer ifMatch) {
    CallerIdentity actor = authorize();
    return toCourseResponse(courseService.change(new CourseFunctionPolicyAdminService.CourseChange(
        organizations.organizationFilter(), courseId, parse(function), body.toCommand(), actor.delegatedUserId(),
        ifMatch)));
  }

  /** @param function función (admite minúsculas)
   * @param courseId cohorte
   * @param mode modo simulado
   * @return impacto estimado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/courses/{courseId}/impact")
  public ImpactResponse courseImpact(@PathVariable String function, @PathVariable UUID courseId,
      @RequestParam String mode) {
    authorize();
    return toResponse(courseService.impact(organizations.organizationFilter(), courseId, parse(function),
        parseMode(mode)));
  }

  /** @param function función (admite minúsculas)
   * @param courseId cohorte
   * @param body baja solicitada
   * @return excepción removida o baja programada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/{function}/courses/{courseId}")
  public CoursePolicyResponse removeCourse(@PathVariable String function, @PathVariable UUID courseId,
      @RequestBody RemoveCourseRequest body) {
    CallerIdentity actor = authorize();
    return toCourseResponse(courseService.remove(organizations.organizationFilter(), courseId, parse(function),
        new CourseFunctionPolicyAdminService.Removal(body.reason(), body.effectiveAt(), body.version(),
            Boolean.TRUE.equals(body.acknowledgeDependents()), actor.delegatedUserId())));
  }

  /** @param function función (admite minúsculas)
   * @param courseId cohorte
   * @return historial del curso */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/courses/{courseId}/history")
  public HistoryList courseHistory(@PathVariable String function, @PathVariable UUID courseId) {
    authorize();
    return new HistoryList(courseService.history(organizations.organizationFilter(), courseId, parse(function))
        .stream().map(FunctionPolicyController::toResponse).toList());
  }

  private CallerIdentity authorize() {
    if (HumanPrincipalSupport.isHumanCaller()) {
      return HumanPrincipalSupport.requireUser();
    }
    return GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope, adminDelegatingServices);
  }

  /**
   * La ruta acepta minúsculas, como {@code model-assignments}.
   *
   * @param raw valor del segmento de ruta
   * @return la función correspondiente
   */
  private static ModelFunction parse(String raw) {
    String normalized = raw.toUpperCase(Locale.ROOT);
    ModelFunction parsed = java.util.Arrays.stream(ModelFunction.values())
        .filter(candidate -> candidate.name().equals(normalized))
        .findFirst()
        .orElseThrow(() -> CourseModelAssignmentController.unknownFunction(raw, "function", null));
    if (!FunctionPolicyAdminService.managedFunctions().contains(parsed)) {
      throw LlmErrorCode.LLM_FUNCTION_POLICY_INVALID.exception(
          "La moderación social es de toda la plataforma y no tiene política", Map.of("function", parsed.name()));
    }
    return parsed;
  }

  private static CodedException invalidValue(String detail, Map<String, Object> params, Throwable cause) {
    return new CodedException(LlmErrorCode.LLM_FUNCTION_POLICY_INVALID.name(), detail, params, List.of(), cause);
  }

  private static FunctionMode parseMode(String raw) {
    try {
      return FunctionMode.valueOf(raw == null ? "" : raw.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException invalid) {
      throw invalidValue("Modo desconocido: " + raw,
          Map.of("field", "mode", "allowed", List.of(FunctionMode.values()).stream().map(Enum::name).toList()),
          invalid).withHttpStatus(org.springframework.http.HttpStatus.BAD_REQUEST.value());
    }
  }

  private static PolicyResponse toResponse(PolicyView view) {
    FunctionAvailabilityPolicy policy = view.policy();
    PendingModeChange pending = policy.pending();
    return new PolicyResponse(policy.function().name(),
        policy.mode() == null ? null : policy.mode().name(), policy.fallbackToOrganization(),
        policy.fallbackCapUsd(), policy.fallbackCapPeriod() == null ? null : policy.fallbackCapPeriod().name(),
        policy.aiHoldHours(),
        pending == null ? null : pending.mode().name(),
        pending == null ? null : pending.effectiveAt(),
        pending == null ? null : pending.requestedBy(),
        pending == null ? null : pending.requestedAt(),
        pendingFallbackOn(pending), pendingCap(pending), pendingPeriod(pending), policy.version(),
        policy.updatedBy(), policy.updatedAt(), view.defaulted(), view.courseExceptions());
  }

  private static ImpactResponse toResponse(Impact impact) {
    return new ImpactResponse(impact.function().name(), impact.mode().name(), impact.coursesAffected(),
        impact.coursesWithoutTutor(),
        impact.dependents().stream().map(FunctionPolicyController::toResponse).toList(),
        impact.teacherKeysAffected());
  }

  private static DependentResponse toResponse(Dependent dependent) {
    return new DependentResponse(dependent.function().name(), dependent.courses());
  }

  private static HistoryResponse toResponse(FunctionPolicyHistoryEntry entry) {
    return new HistoryResponse(entry.action().name(), entry.newMode() == null ? null : entry.newMode().name(),
        entry.effectiveAt(), entry.fallbackToOrganization(), entry.fallbackCapUsd(),
        entry.fallbackCapPeriod() == null ? null : entry.fallbackCapPeriod().name(), entry.aiHoldHours(),
        entry.reason(), entry.actor(), entry.at(), entry.courseCohortId());
  }

  private static CoursePolicyResponse toCourseResponse(CourseFunctionPolicyException exception) {
    FunctionAvailabilityPolicy policy = exception.policy();
    PendingModeChange pending = policy.pending();
    return new CoursePolicyResponse(exception.courseCohortId(), null, policy.function().name(),
        policy.mode() == null ? null : policy.mode().name(), policy.fallbackToOrganization(), policy.fallbackCapUsd(),
        policy.fallbackCapPeriod() == null ? null : policy.fallbackCapPeriod().name(), policy.aiHoldHours(),
        pending == null ? null : pending.mode().name(), pending == null ? null : pending.effectiveAt(),
        pendingFallbackOn(pending), pendingCap(pending), pendingPeriod(pending), exception.pendingRemoval(),
        policy.version(), exception.active(), policy.updatedBy(), policy.updatedAt());
  }

  private static Boolean pendingFallbackOn(PendingModeChange pending) {
    return pending == null || pending.fallback() == null ? null : pending.fallback().toOrganization();
  }

  private static BigDecimal pendingCap(PendingModeChange pending) {
    return pending == null || pending.fallback() == null ? null : pending.fallback().capUsd();
  }

  private static String pendingPeriod(PendingModeChange pending) {
    PendingFallback fallback = pending == null ? null : pending.fallback();
    return fallback == null || fallback.capPeriod() == null ? null : fallback.capPeriod().name();
  }

  // Cuerpo del PUT (adenda §1.2). Los enums viajan como texto para que un
  // valor desconocido sea 422 LLM_FUNCTION_POLICY_INVALID y no un 400; los
  // campos son los de Change.
  public record ChangeRequest(
      String mode,
      @JsonProperty(EFFECTIVE_AT) Instant effectiveAt,
      @JsonProperty(FALLBACK_TO_ORGANIZATION) Boolean fallbackToOrganization,
      @JsonProperty(FALLBACK_CAP_USD) BigDecimal fallbackCapUsd,
      @JsonProperty(FALLBACK_CAP_PERIOD) String fallbackCapPeriod,
      @JsonProperty(AI_HOLD_HOURS) Integer aiHoldHours,
      @JsonProperty(ACKNOWLEDGE_DEPENDENTS) Boolean acknowledgeDependents,
      String reason) {

    Change toCommand() {
      if (fallbackToOrganization == null) {
        throw LlmErrorCode.LLM_FUNCTION_POLICY_INVALID.exception("fallback_to_organization es obligatorio",
            Map.of("field", FALLBACK_TO_ORGANIZATION));
      }
      return new Change(enumOf(FunctionMode.class, mode, "mode"), effectiveAt, fallbackToOrganization,
          fallbackCapUsd, enumOf(FallbackCapPeriod.class, fallbackCapPeriod, FALLBACK_CAP_PERIOD), aiHoldHours,
          Boolean.TRUE.equals(acknowledgeDependents), reason);
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String raw, String field) {
      if (raw == null || raw.isBlank()) {
        return null;
      }
      try {
        return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException invalid) {
        throw invalidValue("Valor desconocido en " + field + ": " + raw, Map.of("field", field), invalid);
      }
    }
  }

  /** @param items una política por función */
  public record PolicyList(List<PolicyResponse> items) { }

  /** @param items excepciones activas */
  public record CoursePolicyList(List<CoursePolicyResponse> items) { }

  /** Body de baja de excepción.
   * @param reason motivo requerido
   * @param effectiveAt fecha efectiva opcional
   * @param version versión esperada
   * @param acknowledgeDependents confirmación de dependientes */
  public record RemoveCourseRequest(String reason, @JsonProperty(EFFECTIVE_AT) Instant effectiveAt, int version,
      @JsonProperty(ACKNOWLEDGE_DEPENDENTS) Boolean acknowledgeDependents) { }

  /* JSON body for a shared course policy change. */
  public record BulkChangeRequest(@JsonProperty("course_ids") List<UUID> courseIds, String mode,
      @JsonProperty(EFFECTIVE_AT) Instant effectiveAt,
      @JsonProperty(FALLBACK_TO_ORGANIZATION) Boolean fallbackToOrganization,
      @JsonProperty(FALLBACK_CAP_USD) BigDecimal fallbackCapUsd,
      @JsonProperty(FALLBACK_CAP_PERIOD) String fallbackCapPeriod,
      @JsonProperty(AI_HOLD_HOURS) Integer aiHoldHours, String reason,
      @JsonProperty("versions") Map<UUID, Integer> versions,
      @JsonProperty(ACKNOWLEDGE_DEPENDENTS) Boolean acknowledgeDependents) {
    FunctionPolicyAdminService.Change toCommand() {
      ChangeRequest request = new ChangeRequest(mode, effectiveAt, fallbackToOrganization, fallbackCapUsd,
          fallbackCapPeriod, aiHoldHours, acknowledgeDependents, reason);
      return request.toCommand();
    }
  }

  /* JSON body for bulk course removal. */
  public record BulkRemovalRequest(@JsonProperty("course_ids") List<UUID> courseIds, String reason,
      @JsonProperty(EFFECTIVE_AT) Instant effectiveAt, Map<UUID, Integer> versions,
      @JsonProperty(ACKNOWLEDGE_DEPENDENTS) Boolean acknowledgeDependents) { }

  /* JSON body for bulk impact lookup. */
  public record BulkImpactRequest(@JsonProperty("course_ids") List<UUID> courseIds, String mode) { }

  /* Aggregate impact and per-course breakdown. */
  public record BulkImpactResponse(ImpactResponse total,
      @JsonProperty("per_course") List<CourseImpactResponse> perCourse) { }

  /* Impact for one course. */
  public record CourseImpactResponse(@JsonProperty("course_id") UUID courseId, ImpactResponse impact) { }

  // Exception state and policy values for a single course.
  // Course id and name identify it; function, mode and fallback define policy.
  // Hold and pending fields describe execution; pendingRemoval marks deletion.
  // Version and active support concurrency; actor and time provide audit data.
  public record CoursePolicyResponse(@JsonProperty("course_id") UUID courseId,
      @JsonProperty("course_name") String courseName, String function, String mode,
      @JsonProperty(FALLBACK_TO_ORGANIZATION) boolean fallbackToOrganization,
      @JsonProperty(FALLBACK_CAP_USD) BigDecimal fallbackCapUsd,
      @JsonProperty(FALLBACK_CAP_PERIOD) String fallbackCapPeriod,
      @JsonProperty(AI_HOLD_HOURS) int aiHoldHours, @JsonProperty("pending_mode") String pendingMode,
      @JsonProperty("pending_effective_at") Instant pendingEffectiveAt,
      @JsonProperty(PENDING_FALLBACK_TO_ORGANIZATION) Boolean pendingFallbackToOrganization,
      @JsonProperty(PENDING_FALLBACK_CAP_USD) BigDecimal pendingFallbackCapUsd,
      @JsonProperty(PENDING_FALLBACK_CAP_PERIOD) String pendingFallbackCapPeriod,
      @JsonProperty("pending_removal") boolean pendingRemoval, int version, boolean active,
      @JsonProperty("updated_by") UUID updatedBy, @JsonProperty("updated_at") Instant updatedAt) { }

  // Política de una función (adenda §1.1): modo, respaldo, retención, el
  // cambio programado (pending_*), versión, quién y cuándo, e is_default
  // (propuesto): true si la función no tiene fila guardada.
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PolicyResponse(
      String function,
      String mode,
      @JsonProperty(FALLBACK_TO_ORGANIZATION) boolean fallbackToOrganization,
      @JsonProperty(FALLBACK_CAP_USD) BigDecimal fallbackCapUsd,
      @JsonProperty(FALLBACK_CAP_PERIOD) String fallbackCapPeriod,
      @JsonProperty(AI_HOLD_HOURS) int aiHoldHours,
      @JsonProperty("pending_mode") String pendingMode,
      @JsonProperty("pending_effective_at") Instant pendingEffectiveAt,
      @JsonProperty("pending_requested_by") UUID pendingRequestedBy,
      @JsonProperty("pending_requested_at") Instant pendingRequestedAt,
      @JsonProperty(PENDING_FALLBACK_TO_ORGANIZATION) Boolean pendingFallbackToOrganization,
      @JsonProperty(PENDING_FALLBACK_CAP_USD) BigDecimal pendingFallbackCapUsd,
      @JsonProperty(PENDING_FALLBACK_CAP_PERIOD) String pendingFallbackCapPeriod,
      int version,
      @JsonProperty("updated_by") UUID updatedBy,
      @JsonProperty("updated_at") Instant updatedAt,
      @JsonProperty("is_default") boolean defaulted,
      @JsonProperty("course_exceptions") int courseExceptions) { }

  /** @param function función consultada
   * @param mode modo simulado
   * @param coursesAffected cursos cuya función cambia de comportamiento
   * @param coursesWithoutTutor cursos sin tutor ni agente; solo MODERATOR
   * @param dependentFunctions funciones que dependen de esta
   * @param teacherKeysAffected activaciones de docentes que dejan de usarse */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record ImpactResponse(
      String function,
      String mode,
      @JsonProperty("courses_affected") int coursesAffected,
      @JsonProperty("courses_without_tutor") Integer coursesWithoutTutor,
      @JsonProperty("dependent_functions") List<DependentResponse> dependentFunctions,
      @JsonProperty("teacher_keys_affected") int teacherKeysAffected) { }

  /** @param function función dependiente
   * @param courses cursos alcanzados */
  public record DependentResponse(String function, int courses) { }

  /** @param items cambios, del más nuevo al más viejo */
  public record HistoryList(List<HistoryResponse> items) { }

  // Registro del historial (adenda §1.5): acción, modo, fecha efectiva,
  // respaldo, retención, motivo y quién lo hizo (nulo si lo aplicó el sistema).
  public record HistoryResponse(
      String action,
      String mode,
      @JsonProperty(EFFECTIVE_AT) Instant effectiveAt,
      @JsonProperty(FALLBACK_TO_ORGANIZATION) boolean fallbackToOrganization,
      @JsonProperty(FALLBACK_CAP_USD) BigDecimal fallbackCapUsd,
      @JsonProperty(FALLBACK_CAP_PERIOD) String fallbackCapPeriod,
      @JsonProperty(AI_HOLD_HOURS) int aiHoldHours,
      String reason,
      @JsonProperty("changed_by") UUID changedBy,
      @JsonProperty("changed_at") Instant changedAt,
      @JsonProperty("course_cohort_id") UUID courseCohortId) { }
}
