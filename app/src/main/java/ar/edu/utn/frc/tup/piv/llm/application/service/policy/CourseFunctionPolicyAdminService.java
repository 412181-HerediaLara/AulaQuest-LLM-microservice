package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingFallback;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Casos de uso de administración de excepciones completas por curso. */
@Service
public class CourseFunctionPolicyAdminService {
  /** Nombre del parámetro de función en errores. */
  private static final String FIELD_FUNCTION = "function";
  /** Excepciones persistidas por curso. */
  private final CourseFunctionPolicyPort coursePolicies;
  /** Política por defecto de organización. */
  private final FunctionPolicyPort organizationPolicies;
  /** Historial de cambios. */
  private final FunctionPolicyHistoryPort policyHistory;
  /** Impacto en cursos y claves activas. */
  private final FunctionPolicyImpactPort impacts;
  /** Organización propietaria de cada cohorte. */
  private final PersonalKeyOrganization courseOrganizations;
  /** Asignaciones de modelos. */
  private final FunctionModelAssignmentPort configs;
  /** Cadenas de candidatos. */
  private final ModelCandidateChainPort chains;
  /** Alcance de organización del request. */
  private final OrganizationScopeContext organizationScope;
  /** Reloj de aplicación. */
  private final Clock clock;
  /** Emisor opcional de avisos al docente. */
  private TeacherNoticePort notices;
  /** Rechecks held jobs after course policy changes. */
  private AiHoldWakeup wakeup;

  // Solicitud de baja: reason, effectiveAt, version, acknowledgeDependents y actor.
  public record Removal(String reason, Instant effectiveAt, int version, boolean acknowledgeDependents, UUID actor) { }

  // Comando inmutable para cambiar la política de una cohorte.
  public record CourseChange(UUID organizationId, UUID courseId, ModelFunction function,
      FunctionPolicyAdminService.Change change, UUID actor, Integer ifMatch) { }

  /* Immutable bulk upsert command. */
  public record BulkChange(UUID organizationId, List<UUID> courseIds, ModelFunction function,
      FunctionPolicyAdminService.Change change, Map<UUID, Integer> versions, UUID actor) { }

  /* Immutable bulk removal command. */
  public record BulkRemoval(UUID organizationId, List<UUID> courseIds, ModelFunction function, String reason,
      Instant effectiveAt, Map<UUID, Integer> versions, boolean acknowledgeDependents, UUID actor) { }

  /* Aggregate impact result. */
  public record BulkImpact(FunctionPolicyAdminService.Impact total,
      List<CourseImpact> perCourse) { }

  /* One course's impact. */
  public record CourseImpact(UUID courseId, FunctionPolicyAdminService.Impact impact) { }

  // History data: policy, modes, action, effective date, actor, reason and course.
  private record HistoryChange(FunctionAvailabilityPolicy policy, FunctionMode previous, FunctionMode next,
      PolicyHistoryAction action, Instant effectiveAt, UUID actor, String reason, UUID courseId) { }

  /** Builds the service.
   * @param dependencies service ports and clock */
  @Autowired
  public CourseFunctionPolicyAdminService(CourseFunctionPolicyDependencies dependencies) {
    this.coursePolicies = dependencies.coursePolicies();
    this.organizationPolicies = dependencies.organizationPolicies();
    this.policyHistory = dependencies.history();
    this.impacts = dependencies.impacts();
    this.courseOrganizations = dependencies.courseOrganizations();
    this.configs = dependencies.availabilityPorts().configs();
    this.chains = dependencies.availabilityPorts().chains();
    this.organizationScope = dependencies.availabilityPorts().organizations();
    this.clock = dependencies.clock();
  }

  /** @param noticesParam avisos al dueño de la activación del curso */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** @param wakeupParam held-job reviewer */
  @Autowired(required = false)
  void setWakeup(AiHoldWakeup wakeupParam) {
    this.wakeup = wakeupParam;
  }

  /** Lista excepciones activas de una función.
   * @param organizationId organización
   * @param function función
   * @return excepciones activas */
  @Transactional(readOnly = true)
  public List<CourseFunctionPolicyException> list(UUID organizationId, ModelFunction function) {
    return coursePolicies.findAll(organizationId, function);
  }

  /** Obtiene la excepción activa de un curso.
   * @param organizationId organización
   * @param courseId cohorte
   * @param function función
   * @return excepción activa */
  @Transactional(readOnly = true)
  public CourseFunctionPolicyException get(UUID organizationId, UUID courseId, ModelFunction function) {
    requireCourseOrganization(organizationId, courseId);
    return coursePolicies.findAny(organizationId, courseId, function)
        .filter(exception -> exception.active() || exception.policy().pending() != null).orElseThrow(this::courseNotFound);
  }

  /** Crea o actualiza una excepción.
   * @param request comando completo
   * @return excepción guardada */
  @Transactional
  public CourseFunctionPolicyException change(CourseChange request) {
    UUID organizationId = request.organizationId();
    UUID courseId = request.courseId();
    ModelFunction function = request.function();
    FunctionPolicyAdminService.Change change = request.change();
    UUID actor = request.actor();
    Integer ifMatch = request.ifMatch();
    requireManaged(function);
    requireCourseOrganization(organizationId, courseId);
    FunctionPolicyAdminService.validate(function, change);
    FunctionPolicyAdminService.requireAcknowledged(function, change);
    requireServableFallback(organizationId, courseId, function, change);
    CourseFunctionPolicyException saved = coursePolicies.findAny(organizationId, courseId, function).orElse(null);
    FunctionAvailabilityPolicy current = saved == null
        ? FunctionAvailabilityPolicy.defaultFor(organizationId, function) : saved.policy();
    if (ifMatch != null && ifMatch != current.version()) {
      throw stale(function, ifMatch);
    }
    Instant now = clock.instant();
    Instant effective = FunctionAvailabilityPolicy.schedule(now, change.mode(), change.effectiveAt());
    boolean immediate = !effective.isAfter(now);
    int hold = change.aiHoldHours() == null ? current.aiHoldHours() : change.aiHoldHours();
    // Programado: modo y respaldo quedan pendientes; lo vigente no cambia.
    FunctionAvailabilityPolicy target = immediate
        ? new FunctionAvailabilityPolicy(organizationId, function, change.mode(), change.fallbackToOrganization(),
            change.fallbackCapUsd(), change.fallbackCapPeriod(), hold, null, current.version(), actor, null)
        : new FunctionAvailabilityPolicy(organizationId, function, current.mode(), current.fallbackToOrganization(),
            current.fallbackCapUsd(), current.fallbackCapPeriod(), hold, null, current.version(), actor, null);
    try {
      CourseFunctionPolicyException result;
      if (immediate) {
        result = coursePolicies.save(courseId, target, current.version());
        policyHistory.append(courseEntry(new HistoryChange(result.policy(), current.mode(), change.mode(),
            PolicyHistoryAction.CHANGED, now, actor, change.reason(), courseId)));
      } else {
        PendingFallback fallback = FunctionPolicyAdminService.pendingFallback(change);
        PendingModeChange pending = new PendingModeChange(change.mode(), effective, actor, now, fallback);
        result = coursePolicies.schedule(new CourseFunctionPolicyPort.Schedule(courseId, target, pending, false,
            current.version()));
        policyHistory.append(courseEntry(new HistoryChange(scheduledView(result.policy(), fallback), current.mode(),
            change.mode(), PolicyHistoryAction.SCHEDULED, effective, actor, change.reason(), courseId)));
      }
      notifyCourse(organizationId, courseId, function, change.mode(), result.policy().version(),
          immediate ? null : effective);
      wakeHeld();
      return result;
    } catch (FunctionPolicyConflictException conflict) {
      throw stale(function, current.version(), conflict);
    }
  }

  /** Elimina inmediatamente o programa la baja de una excepción.
   * @param organizationId organización
   * @param courseId cohorte
   * @param function función
   * @param removal pedido de baja
   * @return excepción actualizada */
  @Transactional
  public CourseFunctionPolicyException remove(UUID organizationId, UUID courseId, ModelFunction function,
      Removal removal) {
    String reason = removal.reason();
    Instant effectiveAt = removal.effectiveAt();
    int version = removal.version();
    boolean acknowledgeDependents = removal.acknowledgeDependents();
    UUID actor = removal.actor();
    requireManaged(function);
    requireCourseOrganization(organizationId, courseId);
    CourseFunctionPolicyException exception = coursePolicies.find(organizationId, courseId, function)
        .orElseThrow(this::courseNotFound);
    if (exception.policy().version() != version) {
      throw stale(function, version);
    }
    FunctionAvailabilityPolicy organization = organizationPolicies.find(organizationId, function)
        .orElseGet(() -> FunctionAvailabilityPolicy.defaultFor(organizationId, function));
    FunctionMode targetMode = organization.effectiveAt(clock.instant()).orElse(FunctionMode.ORGANIZATION);
    FunctionPolicyAdminService.Change removalCommand = new FunctionPolicyAdminService.Change(targetMode, effectiveAt,
        organization.fallbackToOrganization(), organization.fallbackCapUsd(), organization.fallbackCapPeriod(),
        organization.aiHoldHours(), acknowledgeDependents, reason);
    FunctionPolicyAdminService.validate(function, removalCommand);
    FunctionPolicyAdminService.requireAcknowledged(function, removalCommand);
    requireServableFallback(organizationId, courseId, function, removalCommand);
    Instant now = clock.instant();
    Instant effective = FunctionAvailabilityPolicy.schedule(now, targetMode, effectiveAt);
    try {
      if (!effective.isAfter(now)) {
        var removed = coursePolicies.remove(new CourseFunctionPolicyPort.Removal(courseId, organizationId, function,
            actor, reason.strip(), version));
        policyHistory.append(courseEntry(new HistoryChange(exception.policy(), exception.policy().mode(), targetMode,
            PolicyHistoryAction.REMOVED, now, actor, reason, courseId)));
        notifyCourse(organizationId, courseId, function, targetMode, removed.policy().version(), null);
        wakeHeld();
        return removed;
      }
      PendingModeChange pending = new PendingModeChange(targetMode, effective, actor, now);
      var scheduled = coursePolicies.schedule(new CourseFunctionPolicyPort.Schedule(courseId, exception.policy(),
          pending, true, version));
      policyHistory.append(courseEntry(new HistoryChange(exception.policy(), exception.policy().mode(), targetMode,
          PolicyHistoryAction.SCHEDULED, effective, actor, reason, courseId)));
      notifyCourse(organizationId, courseId, function, targetMode, scheduled.policy().version(), effective);
      return scheduled;
    } catch (FunctionPolicyConflictException conflict) {
      throw stale(function, version, conflict);
    }
  }

  /** Lee el historial del curso.
   * @param organizationId organización
   * @param courseId cohorte
   * @param function función
   * @return historial del curso */
  @Transactional(readOnly = true)
  public List<FunctionPolicyHistoryEntry> history(UUID organizationId, UUID courseId, ModelFunction function) {
    requireCourseOrganization(organizationId, courseId);
    List<FunctionPolicyHistoryEntry> entries = policyHistory.listCourse(organizationId, function, courseId);
    if (entries.isEmpty() && coursePolicies.findAny(organizationId, courseId, function).isEmpty()) {
      throw courseNotFound();
    }
    return entries.reversed();
  }

  /** Calcula el impacto efectivo en el curso.
   * @param organizationId organización
   * @param courseId cohorte
   * @param function función
   * @param mode modo simulado
   * @return impacto estimado */
  @Transactional(readOnly = true)
  public FunctionPolicyAdminService.Impact impact(UUID organizationId, UUID courseId, ModelFunction function,
      FunctionMode mode) {
    requireManaged(function);
    requireCourseOrganization(organizationId, courseId);
    var current = coursePolicies.find(organizationId, courseId, function)
        .map(CourseFunctionPolicyException::policy)
        .orElseGet(() -> organizationPolicies.find(organizationId, function)
            .orElseGet(() -> FunctionAvailabilityPolicy.defaultFor(organizationId, function)));
    if (current.effectiveAt(clock.instant()).orElse(FunctionMode.ORGANIZATION) == mode) {
      return new FunctionPolicyAdminService.Impact(function, mode, 0,
          function == ModelFunction.MODERATOR ? 0 : null, List.of(), 0);
    }
    int keys = impacts.activeKeys(organizationId, function, courseId);
    int affected = mode == FunctionMode.OFF ? 1 : keys > 0 ? 0 : 1;
    Integer withoutTutor = null;
    if (function == ModelFunction.MODERATOR) {
      withoutTutor = mode == FunctionMode.ORGANIZATION ? Integer.valueOf(0) : affected;
    }
    List<FunctionPolicyAdminService.Dependent> dependents = function == ModelFunction.MODERATOR
        ? List.of(new FunctionPolicyAdminService.Dependent(ModelFunction.TUTOR, withoutTutor),
            new FunctionPolicyAdminService.Dependent(ModelFunction.AGENT, withoutTutor)) : List.of();
    return new FunctionPolicyAdminService.Impact(function, mode, affected, withoutTutor, dependents,
        mode == FunctionMode.OFF ? keys : 0);
  }

  private boolean belongsToOrganization(UUID organizationId, UUID courseId) {
    return courseOrganizations.organizationOfCourse(courseId).filter(organizationId::equals).isPresent()
        && organizationScope.organizationFilter().equals(organizationId);
  }

  private void requireCourseOrganization(UUID organizationId, UUID courseId) {
    if (!belongsToOrganization(organizationId, courseId)) {
      throw courseNotFound();
    }
  }

  private void requireServableFallback(UUID organizationId, UUID courseId, ModelFunction function,
      FunctionPolicyAdminService.Change change) {
    if (change.mode() != FunctionMode.TEACHER_KEY_ONLY || !change.fallbackToOrganization()) {
      return;
    }
    try (var ignored = organizationScope.bindOrganization(organizationId)) {
      FunctionAvailabilityResolver.Query query = function.tutorProfile()
          ? FunctionAvailabilityResolver.chainQuery(function, null, () -> {
            try {
              return chains.loadRuntime(function, courseId);
            } catch (FunctionModelNotAssignedException missing) {
              return null;
            }
          })
          : FunctionAvailabilityResolver.query(function, null, () -> configs.findConfiguration(function, courseId));
      if (FunctionAvailabilityResolver.none().organization(query).unavailable()) {
        throw new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL,
            "El curso no tiene un modelo habilitado para esta función", Map.of(FIELD_FUNCTION, function.name()));
      }
    }
  }

  private void notifyCourse(UUID organizationId, UUID courseId, ModelFunction function, FunctionMode mode,
      int version, Instant effectiveAt) {
    if (notices != null) {
      notices.courseModeChanged(new TeacherNoticePort.CourseModeChange(organizationId, courseId, function, mode,
          version, effectiveAt));
    }
  }

  private void wakeHeld() {
    if (wakeup != null) {
      AfterCommit.run(wakeup::review);
    }
  }

  // La política con el respaldo programado, para anotarlo en SCHEDULED.
  private static FunctionAvailabilityPolicy scheduledView(FunctionAvailabilityPolicy policy,
      PendingFallback fallback) {
    return new FunctionAvailabilityPolicy(policy.organizationId(), policy.function(), policy.mode(),
        fallback.toOrganization(), fallback.capUsd(), fallback.capPeriod(), policy.aiHoldHours(), null,
        policy.version(), policy.updatedBy(), policy.updatedAt());
  }

  private static FunctionPolicyHistoryEntry courseEntry(HistoryChange change) {
    FunctionAvailabilityPolicy policy = change.policy();
    return new FunctionPolicyHistoryEntry(policy.organizationId(), policy.function(), change.action(),
        change.previous(), change.next(),
        policy.fallbackToOrganization(), policy.fallbackCapUsd(), policy.fallbackCapPeriod(), policy.aiHoldHours(),
        change.effectiveAt(), change.actor(), change.reason().strip(), null, change.courseId());
  }

  private static void requireManaged(ModelFunction function) {
    if (!FunctionPolicyAdminService.managedFunctions().contains(function)) {
      throw new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_INVALID, "La función no admite políticas",
          Map.of(FIELD_FUNCTION, function.name()));
    }
  }

  private CodedException courseNotFound() {
    return new CodedException("LLM_COURSE_COHORT_NOT_FOUND", "No se encontró la excepción de política del curso",
        Map.of());
  }

  private static CodedException stale(ModelFunction function, int version) {
    return stale(function, version, null);
  }

  private static CodedException stale(ModelFunction function, int version, Throwable cause) {
    return new CodedException(CatalogCodes.CONFLICT, "La política cambió desde la versión leída",
        Map.of("function", function.name(), "version", version), List.of(), cause);
  }
}
