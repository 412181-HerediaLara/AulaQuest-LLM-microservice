package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.AiHoldWakeup;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingFallback;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Casos de uso del admin sobre la política de cada función (M2, ADR-032):
 * listar, cambiar, calcular el impacto, cancelar el cambio programado y
 * leer el historial. Toda la lógica vive acá; el controlador solo mapea.
 * Nunca borra filas (C10): cancelar limpia los {@code pending_*} y anota.
 */
@Service
public class FunctionPolicyAdminService {
  /** Clave de params con la función. */
  private static final String FUNCTION = "function";
  /** Clave de params con el campo inválido. */
  private static final String FIELD = "field";
  /** Tope de las horas de retención: un año (propuesto). */
  static final int MAX_AI_HOLD_HOURS = 24 * 365;
  /** Tope del monto de respaldo: lo que admite NUMERIC(12,4). */
  static final BigDecimal MAX_CAP_USD = new BigDecimal("99999999");
  /** Decimales que guarda la columna del tope. */
  static final int CAP_SCALE = 4;
  /** Motivo del historial cuando quien cancela no da uno. */
  static final String DEFAULT_CANCEL_REASON = "Cancelado por el administrador";
  /** Funciones que admiten key personal del docente (derivadas de PersonalKeyUse). */
  private static final Set<ModelFunction> TEACHER_KEY_FUNCTIONS = Arrays.stream(PersonalKeyUse.values())
      .map(PersonalKeyUse::function)
      .collect(Collectors.toUnmodifiableSet());

  /** Políticas guardadas. */
  private final FunctionPolicyPort policies;
  /** Historial solo de inserción. */
  private final FunctionPolicyHistoryPort historyLog;
  /** Cursos y activaciones que conoce este servicio. */
  private final FunctionPolicyImpactPort impacts;
  /** Reloj, para fijar la fecha efectiva y el pedido. */
  private final Clock clock;
  /** Avisos in-app del cambio, o {@code null}. */
  private TeacherNoticePort notices;
  /** Despierta lo retenido al volver a ORGANIZATION, o {@code null}. */
  private AiHoldWakeup wakeup;
  /** Asignaciones de modelo de la organización. */
  private final FunctionModelAssignmentPort configs;
  /** Cadenas de candidatos de la organización. */
  private final ModelCandidateChainPort chains;
  /** Ámbito de organización de la llamada. */
  private final OrganizationScopeContext organizations;

  /** Constructor con persistencia y reloj por organización.
   * @param policiesParam políticas guardadas
   * @param historyParam historial
   * @param impactsParam conteos de cursos y activaciones
   * @param clockParam reloj
   * @param availabilityPortsParam puertos de disponibilidad */
  @Autowired
  public FunctionPolicyAdminService(FunctionPolicyPort policiesParam, FunctionPolicyHistoryPort historyParam,
      FunctionPolicyImpactPort impactsParam, Clock clockParam, FunctionPolicyAvailabilityPorts availabilityPortsParam) {
    this.policies = java.util.Objects.requireNonNull(policiesParam, "policiesParam");
    this.historyLog = java.util.Objects.requireNonNull(historyParam, "historyParam");
    this.impacts = java.util.Objects.requireNonNull(impactsParam, "impactsParam");
    this.clock = java.util.Objects.requireNonNull(clockParam, "clockParam");
    FunctionPolicyAvailabilityPorts requiredPorts = java.util.Objects.requireNonNull(availabilityPortsParam,
        "availabilityPortsParam");
    this.configs = java.util.Objects.requireNonNull(requiredPorts.configs(), "configs");
    this.chains = java.util.Objects.requireNonNull(requiredPorts.chains(), "chains");
    this.organizations = java.util.Objects.requireNonNull(requiredPorts.organizations(), "organizations");
  }

  /** @param noticesParam avisos in-app del cambio de modo */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** @param wakeupParam despertador de lo retenido por la política */
  @Autowired(required = false)
  void setWakeup(AiHoldWakeup wakeupParam) {
    this.wakeup = wakeupParam;
  }

  /** Política de una función, con si es el default sin guardar.
   * @param policy política (guardada o default)
   * @param defaulted {@code true} si la función no tiene fila
   * @param courseExceptions cantidad de excepciones activas por curso */
  public record PolicyView(FunctionAvailabilityPolicy policy, boolean defaulted, int courseExceptions) { }

  // Pedido de cambio sin sintaxis HTTP: mode (obligatorio), effectiveAt
  // (null: la regla por defecto), respaldo y tope, aiHoldHours (null: conserva),
  // acknowledgeDependents y reason (obligatorio).
  public record Change(FunctionMode mode, Instant effectiveAt, boolean fallbackToOrganization,
      BigDecimal fallbackCapUsd, FallbackCapPeriod fallbackCapPeriod, Integer aiHoldHours,
      boolean acknowledgeDependents, String reason) { }

  /** Funciones dependientes con la cantidad de cursos alcanzados.
   * @param function función dependiente
   * @param courses cursos alcanzados */
  public record Dependent(ModelFunction function, int courses) { }

  /** @param function función consultada
   * @param mode modo simulado
   * @param coursesAffected cursos cuya función cambia
   * @param coursesWithoutTutor cursos sin tutor ni agente
   * @param dependents funciones que dependen de esta
   * @param teacherKeysAffected activaciones de docentes afectadas */
  public record Impact(ModelFunction function, FunctionMode mode, int coursesAffected,
      Integer coursesWithoutTutor, List<Dependent> dependents, int teacherKeysAffected) { }

  /** Funciones con política: todas salvo la moderación social.
   * @return las funciones, en el orden del enum */
  public static List<ModelFunction> managedFunctions() {
    return Arrays.stream(ModelFunction.values()).filter(FunctionPolicyAdminService::managed).toList();
  }

  /**
   * @param organizationId organización del pedido
   * @return una política por función; las sin fila salen con el default
   */
  @Transactional(readOnly = true)
  public List<PolicyView> list(UUID organizationId) {
    Map<ModelFunction, FunctionAvailabilityPolicy> saved = new java.util.EnumMap<>(ModelFunction.class);
    policies.findAll(organizationId).forEach(policy -> saved.put(policy.function(), policy));
    List<PolicyView> views = new ArrayList<>();
    for (ModelFunction function : managedFunctions()) {
      FunctionAvailabilityPolicy policy = saved.get(function);
      views.add(policy == null
          ? new PolicyView(FunctionAvailabilityPolicy.defaultFor(organizationId, function), true,
              policies.countCourseExceptions(organizationId, function))
          : new PolicyView(policy, false, policies.countCourseExceptions(organizationId, function)));
    }
    return views;
  }

  // Cambia modo y respaldo: ORGANIZATION rige en el acto; los demás quedan
  // pendientes con su fecha y su respaldo. La retención se guarda en el acto.
  /** @param organizationId organización del pedido
   * @param function función a cambiar
   * @param change pedido
   * @param actor quien lo pide
   * @param ifMatch versión que el cliente leyó, o {@code null} para usar la vigente
   * @return la política resultante */
  @Transactional
  public PolicyView change(UUID organizationId, ModelFunction function, Change change, UUID actor,
      Integer ifMatch) {
    requireManaged(function);
    FunctionAvailabilityPolicy current = policies.find(organizationId, function)
        .orElseGet(() -> FunctionAvailabilityPolicy.defaultFor(organizationId, function));
    if (ifMatch != null && ifMatch != current.version()) {
      throw staleVersion(function, ifMatch);
    }
    validate(function, change);
    requireAcknowledged(function, change);
    requireServableFallback(organizationId, function, change);
    Instant now = clock.instant();
    Instant effective = change.mode() == null ? now
        : FunctionAvailabilityPolicy.schedule(now, change.mode(), change.effectiveAt());
    boolean immediate = !effective.isAfter(now);
    FunctionAvailabilityPolicy target = target(current, change, actor, immediate);
    try {
      return apply(organizationId, current, target, change, actor, new Timing(now, effective, immediate));
    } catch (FunctionPolicyConflictException conflict) {
      throw staleVersion(function, current.version(), conflict);
    }
  }

  /** Impacto de cambiar la función a {@code mode}; cuenta el peor caso.
   * @param organizationId organización del pedido
   * @param function función a cambiar
   * @param mode modo simulado
   * @return el impacto */

  @Transactional(readOnly = true)
  public Impact impact(UUID organizationId, ModelFunction function, FunctionMode mode) {
    requireManaged(function);
    if (mode == FunctionMode.TEACHER_KEY_ONLY && !TEACHER_KEY_FUNCTIONS.contains(function)) {
      throw new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_MODE_UNSUPPORTED,
          "Esta función no admite key del docente: elegí La organización o Apagada.",
          Map.of(FUNCTION, function.name()));
    }
    FunctionMode today = policies.find(organizationId, function)
        .flatMap(policy -> policy.effectiveAt(clock.instant()))
        .orElse(FunctionMode.ORGANIZATION);
    if (today == mode) {
      return new Impact(function, mode, 0, zeroIfModerator(function), dependents(function, 0), 0);
    }
    int applicableCourses = impacts.courses(organizationId, function);
    int withoutKey = applicableCourses - impacts.coursesWithActiveKey(organizationId, function);
    int affected = mode == FunctionMode.OFF ? applicableCourses : withoutKey;
    int keys = mode == FunctionMode.OFF ? impacts.activeKeys(organizationId, function) : 0;
    int withoutTutor = mode == FunctionMode.ORGANIZATION ? 0 : affected;
    return new Impact(function, mode, affected,
        function == ModelFunction.MODERATOR ? Integer.valueOf(withoutTutor) : null,
        dependents(function, withoutTutor), keys);
  }

  /** Cancela el cambio programado y anota CANCELLED en el historial.
   * @param organizationId organización del pedido
   * @param function función
   * @param actor quien cancela
   * @param reason motivo; en blanco usa uno por defecto
   * @return la política sin cambio programado */

  @Transactional
  public PolicyView cancelPending(UUID organizationId, ModelFunction function, UUID actor, String reason) {
    requireManaged(function);
    FunctionAvailabilityPolicy current = policies.find(organizationId, function).orElse(null);
    if (current == null || current.pending() == null) {
      throw new CodedException(CatalogCodes.CONFLICT, "La función no tiene un cambio programado",
          Map.of(FUNCTION, function.name()));
    }
    PendingModeChange pending = current.pending();
    if (pending.isDue(clock.instant())) {
      throw new CodedException(CatalogCodes.CONFLICT, "El cambio programado ya rige y no se puede cancelar",
          Map.of(FUNCTION, function.name()));
    }
    String why = reason == null || reason.isBlank() ? DEFAULT_CANCEL_REASON : reason.strip();
    requireReasonLength(why);
    FunctionAvailabilityPolicy cleared;
    try {
      cleared = policies.clearPending(organizationId, function, actor, current.version());
    } catch (FunctionPolicyConflictException conflict) {
      throw staleVersion(function, current.version(), conflict);
    }
    historyLog.append(entry(current, PolicyHistoryAction.CANCELLED, current.mode(), pending.mode(),
        pending.effectiveAt(), actor, why));
    return view(organizationId, cleared, false);
  }

  /**
   * @param organizationId organización del pedido
   * @param function función
   * @return el historial, del más nuevo al más viejo
   */
  @Transactional(readOnly = true)
  public List<FunctionPolicyHistoryEntry> history(UUID organizationId, ModelFunction function) {
    requireManaged(function);
    List<FunctionPolicyHistoryEntry> entries = new ArrayList<>(historyLog.list(organizationId, function));
    java.util.Collections.reverse(entries);
    return entries;
  }

  /**
   * Cuándo se pidió, desde cuándo rige y si rige ya.
   *
   * @param now instante del pedido
   * @param effective instante desde el que rige
   * @param immediate si rige ya
   */
  private record Timing(Instant now, Instant effective, boolean immediate) { }

  private PolicyView apply(UUID organizationId, FunctionAvailabilityPolicy current, FunctionAvailabilityPolicy target,
      Change change, UUID actor, Timing timing) {
    FunctionMode mode = change.mode();
    Instant now = timing.now();
    Instant effective = timing.effective();
    boolean immediate = timing.immediate();
    PendingModeChange replaced = current.pending();
    FunctionAvailabilityPolicy saved = policies.save(target);
    if (immediate) {
      if (replaced != null) {
        saved = policies.clearPending(organizationId, current.function(), actor, saved.version());
        historyLog.append(entry(current, PolicyHistoryAction.CANCELLED, current.mode(), replaced.mode(),
            replaced.effectiveAt(), actor, supersededReason(change.reason())));
      }
      historyLog.append(entry(saved, PolicyHistoryAction.CHANGED, current.mode(), mode, now, actor, change.reason()));
      announceApplied(saved, mode, actor);
      if (mode == FunctionMode.ORGANIZATION || change.fallbackToOrganization() && !current.fallbackToOrganization()) {
        wakeHeld();
      }
      return view(organizationId, saved, false);
    }
    if (replaced != null) {
      historyLog.append(entry(current, PolicyHistoryAction.CANCELLED, current.mode(), replaced.mode(),
          replaced.effectiveAt(), actor, supersededReason(change.reason())));
    }
    PendingFallback fallback = pendingFallback(change);
    FunctionAvailabilityPolicy scheduled = policies.schedulePending(organizationId, current.function(),
        new PendingModeChange(mode, effective, actor, now, fallback), saved.version());
    historyLog.append(scheduledEntry(scheduled, fallback, new HistoryNote(current.mode(), mode, effective, actor,
        change.reason())));
    if (notices != null && mode != null) {
      notices.modeChangeScheduled(organizationId, current.function(), mode, effective, actor);
    }
    return view(organizationId, scheduled, false);
  }

  private PolicyView view(UUID organizationId, FunctionAvailabilityPolicy policy, boolean defaulted) {
    return new PolicyView(policy, defaulted, policies.countCourseExceptions(organizationId, policy.function()));
  }

  // Rige ya: vuelta a ORGANIZATION avisa a los dueños de keys; otro modo, a
  // los dueños de la función y al ADMIN.
  private void announceApplied(FunctionAvailabilityPolicy saved, FunctionMode mode, UUID actor) {
    if (notices == null || mode == null) {
      return;
    }
    if (mode == FunctionMode.ORGANIZATION) {
      notices.returnedToOrganization(saved.organizationId(), saved.function(), saved.version());
    } else {
      notices.modeChanged(saved.organizationId(), saved.function(), mode, actor, saved.version());
    }
  }

  // Después de confirmar: el despertador tiene que ver la política ya guardada.
  private void wakeHeld() {
    if (wakeup != null) {
      AfterCommit.run(wakeup::review);
    }
  }

  private static FunctionAvailabilityPolicy target(FunctionAvailabilityPolicy current, Change change, UUID actor,
      boolean immediate) {
    int hold = change.aiHoldHours() == null ? current.aiHoldHours() : change.aiHoldHours();
    if (!immediate) {
      // TEACHER_KEY_ONLY u OFF con fecha futura: modo y respaldo quedan
      // pendientes; lo vigente no cambia salvo la retención.
      pendingFallback(change);
      return new FunctionAvailabilityPolicy(current.organizationId(), current.function(), current.mode(),
          current.fallbackToOrganization(), current.fallbackCapUsd(), current.fallbackCapPeriod(), hold, null,
          current.version(), actor, null);
    }
    FunctionMode stored = change.mode() == null ? current.mode() : change.mode();
    try {
      return new FunctionAvailabilityPolicy(current.organizationId(), current.function(), stored,
          change.fallbackToOrganization(), change.fallbackCapUsd(), change.fallbackCapPeriod(), hold, null,
          current.version(), actor, null);
    } catch (IllegalArgumentException invalid) {
      throw invalid(invalid.getMessage(), Map.of(), invalid);
    }
  }

  /** El respaldo pedido, para que rija junto con el modo programado.
   * @param change pedido
   * @return el respaldo pedido, validado */
  static PendingFallback pendingFallback(Change change) {
    try {
      return new PendingFallback(change.fallbackToOrganization(), change.fallbackCapUsd(),
          change.fallbackCapPeriod());
    } catch (IllegalArgumentException invalid) {
      throw invalid(invalid.getMessage(), Map.of(), invalid);
    }
  }

  static void validate(ModelFunction function, Change change) {
    if (change.mode() == null) {
      throw invalid("El modo es obligatorio", Map.of(FIELD, "mode"));
    }
    if (change.mode() == FunctionMode.TEACHER_KEY_ONLY && !TEACHER_KEY_FUNCTIONS.contains(function)) {
      throw new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_MODE_UNSUPPORTED,
          "Esta función no admite key del docente: elegí La organización o Apagada.",
          Map.of(FUNCTION, function.name()));
    }
    if (change.reason() == null || change.reason().isBlank()) {
      throw invalid("El motivo es obligatorio", Map.of(FIELD, "reason"));
    }
    requireReasonLength(change.reason());
    if (change.aiHoldHours() != null && (change.aiHoldHours() <= 0 || change.aiHoldHours() > MAX_AI_HOLD_HOURS)) {
      throw invalid("Las horas de retención van de 1 a " + MAX_AI_HOLD_HOURS, Map.of(FIELD, "ai_hold_hours"));
    }
    BigDecimal cap = change.fallbackCapUsd();
    if (cap != null && (cap.compareTo(MAX_CAP_USD) > 0 || cap.stripTrailingZeros().scale() > CAP_SCALE)) {
      throw invalid("El tope de respaldo excede lo que se puede guardar", Map.of(FIELD, "fallback_cap_usd"));
    }
  }

  private static void requireReasonLength(String reason) {
    if (reason.strip().length() > FunctionPolicyHistoryEntry.MAX_REASON_LENGTH) {
      throw invalid("El motivo admite hasta " + FunctionPolicyHistoryEntry.MAX_REASON_LENGTH + " caracteres",
          Map.of(FIELD, "reason"));
    }
  }

  /**
   * Decisión 4: apagar o limitar el moderador deja tutor y agente bloqueados.
   *
   * @param function función a cambiar
   * @param change cambio pedido
   */
  static void requireAcknowledged(ModelFunction function, Change change) {
    boolean leavesDependentsBlocked = function == ModelFunction.MODERATOR
        && change.mode() != null && !change.mode().takesEffectImmediately();
    if (leavesDependentsBlocked && !change.acknowledgeDependents()) {
      throw new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED,
          "Cambiar el moderador deja al tutor y al agente bloqueados: confirmá las funciones que dependen",
          Map.of("function", function.name(),
              "dependents", List.of(ModelFunction.TUTOR.name(), ModelFunction.AGENT.name())));
    }
  }

  private static List<Dependent> dependents(ModelFunction function, int courses) {
    if (function != ModelFunction.MODERATOR) {
      return List.of();
    }
    return List.of(new Dependent(ModelFunction.TUTOR, courses), new Dependent(ModelFunction.AGENT, courses));
  }

  private static Integer zeroIfModerator(ModelFunction function) {
    return function == ModelFunction.MODERATOR ? 0 : null;
  }

  private static FunctionPolicyHistoryEntry entry(FunctionAvailabilityPolicy policy, PolicyHistoryAction action,
      FunctionMode previous, FunctionMode next, Instant effectiveAt, UUID actor, String reason) {
    return new FunctionPolicyHistoryEntry(policy.organizationId(), policy.function(), action, previous, next,
        policy.fallbackToOrganization(), policy.fallbackCapUsd(), policy.fallbackCapPeriod(), policy.aiHoldHours(),
        effectiveAt, actor, reason.strip(), null, null);
  }

  // Datos de una entrada del historial que no salen de la política: modo
  // anterior y nuevo, desde cuándo rige, quién lo pidió y el motivo.
  record HistoryNote(FunctionMode previous, FunctionMode next, Instant effectiveAt, UUID actor, String reason) { }

  /** SCHEDULED anota el respaldo programado, no el vigente.
   * @param policy política guardada
   * @param fallback respaldo programado
   * @param note modos, fecha, quién y motivo
   * @return la entrada */
  static FunctionPolicyHistoryEntry scheduledEntry(FunctionAvailabilityPolicy policy, PendingFallback fallback,
      HistoryNote note) {
    return new FunctionPolicyHistoryEntry(policy.organizationId(), policy.function(), PolicyHistoryAction.SCHEDULED,
        note.previous(), note.next(), fallback.toOrganization(), fallback.capUsd(), fallback.capPeriod(),
        policy.aiHoldHours(), note.effectiveAt(), note.actor(), note.reason().strip(), null, null);
  }

  private void requireServableFallback(UUID organizationId, ModelFunction function, Change change) {
    if (change.mode() == FunctionMode.TEACHER_KEY_ONLY && change.fallbackToOrganization()
        && !organizationServes(organizationId, function)) {
      throw new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL,
          "La organización no tiene un modelo habilitado para esta función: asigná uno antes de activar el respaldo.",
          Map.of(FUNCTION, function.name()));
    }
  }

  private boolean organizationServes(UUID organizationId, ModelFunction function) {
    try (var ignored = organizations.bindOrganization(organizationId)) {
      FunctionAvailabilityResolver.Query query;
      if (function.tutorProfile()) {
        query = FunctionAvailabilityResolver.chainQuery(function, null, () -> {
          try {
            return chains.loadRuntime(function);
          } catch (FunctionModelNotAssignedException notAssigned) {
            return null;
          }
        });
      } else {
        query = FunctionAvailabilityResolver.query(function, null, () -> configs.findConfiguration(function));
      }
      return !FunctionAvailabilityResolver.none().organization(query).unavailable();
    }
  }

  private static String supersededReason(String reason) {
    String prefix = "Reemplazado por un cambio nuevo: ";
    String full = prefix + reason.strip();
    return full.length() <= FunctionPolicyHistoryEntry.MAX_REASON_LENGTH
        ? full : full.substring(0, FunctionPolicyHistoryEntry.MAX_REASON_LENGTH);
  }

  private static boolean managed(ModelFunction function) {
    return !function.name().startsWith("SOCIAL_MODERATION");
  }

  private static void requireManaged(ModelFunction function) {
    if (!managed(function)) {
      throw invalid("La moderación social es de toda la plataforma y no tiene política",
          Map.of(FUNCTION, function.name()));
    }
  }

  private static CodedException invalid(
      String detail, Map<String, Object> params) {
    return invalid(detail, params, null);
  }

  private static CodedException invalid(
      String detail, Map<String, Object> params, Throwable cause) {
    return new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_INVALID, detail, params, List.of(), cause);
  }

  private static CodedException staleVersion(
      ModelFunction function, int version) {
    return staleVersion(function, version, null);
  }

  private static CodedException staleVersion(
      ModelFunction function, int version, Throwable cause) {
    return new CodedException(CatalogCodes.CONFLICT, "La política cambió: recargá y volvé a intentar",
        Map.of(FUNCTION, function.name(), "version", version), List.of(), cause);
  }
}
