package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PolicyHistoryAction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
  /** Tope de las horas de retención: un año (propuesto). */
  static final int MAX_AI_HOLD_HOURS = 24 * 365;
  /** Tope del monto de respaldo: lo que admite NUMERIC(12,4). */
  static final BigDecimal MAX_CAP_USD = new BigDecimal("99999999");
  /** Decimales que guarda la columna del tope. */
  static final int CAP_SCALE = 4;
  /** Motivo del historial cuando quien cancela no da uno. */
  static final String DEFAULT_CANCEL_REASON = "Cancelado por el administrador";

  /** Políticas guardadas. */
  private final FunctionPolicyPort policies;
  /** Historial solo de inserción. */
  private final FunctionPolicyHistoryPort history;
  /** Cursos y activaciones que conoce este servicio. */
  private final FunctionPolicyImpactPort impacts;
  /** Reloj, para fijar la fecha efectiva y el pedido. */
  private final Clock clock;

  /**
   * @param policiesParam políticas guardadas
   * @param historyParam historial
   * @param impactsParam conteos de cursos y activaciones
   * @param clockParam reloj
   */
  public FunctionPolicyAdminService(FunctionPolicyPort policiesParam, FunctionPolicyHistoryPort historyParam,
      FunctionPolicyImpactPort impactsParam, Clock clockParam) {
    this.policies = policiesParam;
    this.history = historyParam;
    this.impacts = impactsParam;
    this.clock = clockParam;
  }

  /** Política de una función, con si es el default sin guardar.
   * @param policy política (guardada o default)
   * @param defaulted {@code true} si la función no tiene fila */
  public record PolicyView(FunctionAvailabilityPolicy policy, boolean defaulted) { }

  /** Pedido de cambio, ya sin la sintaxis HTTP.
   * @param mode modo pedido; {@code null} solo en AGENT
   * @param effectiveAt fecha efectiva pedida, o {@code null}
   * @param fallbackToOrganization si la key de la organización sirve de respaldo
   * @param fallbackCapUsd tope opcional
   * @param fallbackCapPeriod período del tope
   * @param aiHoldHours horas de retención, o {@code null} para conservar
   * @param acknowledgeDependents si confirmó las funciones que dependen
   * @param reason motivo, obligatorio */
  public record Change(FunctionMode mode, Instant effectiveAt, boolean fallbackToOrganization,
      BigDecimal fallbackCapUsd, FallbackCapPeriod fallbackCapPeriod, Integer aiHoldHours,
      boolean acknowledgeDependents, String reason) { }

  /** Funciones dependientes con la cantidad de cursos alcanzados.
   * @param function función dependiente
   * @param courses cursos alcanzados */
  public record Dependent(ModelFunction function, int courses) { }

  /** Impacto de cambiar una función a un modo.
   * @param function función consultada
   * @param mode modo simulado
   * @param coursesAffected cursos cuya función cambia de comportamiento
   * @param coursesWithoutTutor cursos sin tutor ni agente (solo MODERATOR)
   * @param dependents funciones que dependen de esta (solo MODERATOR)
   * @param teacherKeysAffected activaciones de docentes que dejan de usarse */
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
          ? new PolicyView(FunctionAvailabilityPolicy.defaultFor(organizationId, function), true)
          : new PolicyView(policy, false));
    }
    return views;
  }

  /**
   * Cambia modo y respaldo. ORGANIZATION (o una fecha ya vencida) rige en el
   * acto; TEACHER_KEY_ONLY y OFF quedan pendientes con su fecha efectiva. El
   * respaldo y la retención se guardan en el acto: el pendiente solo lleva
   * el modo.
   *
   * @param organizationId organización del pedido
   * @param function función a cambiar
   * @param change pedido
   * @param actor quien lo pide
   * @param ifMatch versión que el cliente leyó, o {@code null} para usar la vigente
   * @return la política resultante
   */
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
    Instant now = clock.instant();
    Instant effective = change.mode() == null ? now
        : FunctionAvailabilityPolicy.schedule(now, change.mode(), change.effectiveAt());
    boolean immediate = !effective.isAfter(now);
    FunctionAvailabilityPolicy target = target(current, change, actor, immediate);
    try {
      return apply(organizationId, current, target, change, actor, new Timing(now, effective, immediate));
    } catch (FunctionPolicyConflictException conflict) {
      throw staleVersion(function, current.version());
    }
  }

  /**
   * Impacto de cambiar la función a {@code mode}, con lo que este servicio
   * sabe: sus cursos registrados y las activaciones de key personal. No
   * considera el respaldo a la organización: cuenta el peor caso.
   *
   * @param organizationId organización del pedido
   * @param function función a cambiar
   * @param mode modo simulado
   * @return el impacto
   */
  @Transactional(readOnly = true)
  public Impact impact(UUID organizationId, ModelFunction function, FunctionMode mode) {
    requireManaged(function);
    if (function == ModelFunction.AGENT) {
      throw invalid("AGENT no tiene modo propio: hereda el del TUTOR", Map.of("function", function.name()));
    }
    FunctionMode today = policies.find(organizationId, function)
        .flatMap(policy -> policy.effectiveAt(clock.instant()))
        .orElse(FunctionMode.ORGANIZATION);
    if (today == mode) {
      return new Impact(function, mode, 0, zeroIfModerator(function), dependents(function, 0), 0);
    }
    int withoutKey = impacts.courses(organizationId) - impacts.coursesWithActiveKey(organizationId, function);
    int affected = mode == FunctionMode.OFF ? impacts.courses(organizationId) : withoutKey;
    int keys = mode == FunctionMode.OFF ? impacts.activeKeys(organizationId, function) : 0;
    int withoutTutor = mode == FunctionMode.ORGANIZATION ? 0 : affected;
    return new Impact(function, mode, affected,
        function == ModelFunction.MODERATOR ? Integer.valueOf(withoutTutor) : null,
        dependents(function, withoutTutor), keys);
  }

  /**
   * Cancela el cambio programado: limpia los {@code pending_*}, deja la fila y
   * anota CANCELLED en el historial.
   *
   * @param organizationId organización del pedido
   * @param function función
   * @param actor quien cancela
   * @param reason motivo; en blanco usa uno por defecto
   * @return la política sin cambio programado
   */
  @Transactional
  public PolicyView cancelPending(UUID organizationId, ModelFunction function, UUID actor, String reason) {
    requireManaged(function);
    FunctionAvailabilityPolicy current = policies.find(organizationId, function).orElse(null);
    if (current == null || current.pending() == null) {
      throw new CodedException(CatalogCodes.CONFLICT, "La función no tiene un cambio programado",
          Map.of("function", function.name()));
    }
    PendingModeChange pending = current.pending();
    if (pending.isDue(clock.instant())) {
      throw new CodedException(CatalogCodes.CONFLICT, "El cambio programado ya rige y no se puede cancelar",
          Map.of("function", function.name()));
    }
    String why = reason == null || reason.isBlank() ? DEFAULT_CANCEL_REASON : reason.strip();
    requireReasonLength(why);
    FunctionAvailabilityPolicy cleared;
    try {
      cleared = policies.clearPending(organizationId, function, actor, current.version());
    } catch (FunctionPolicyConflictException conflict) {
      throw staleVersion(function, current.version());
    }
    history.append(entry(current, PolicyHistoryAction.CANCELLED, current.mode(), pending.mode(),
        pending.effectiveAt(), actor, why));
    return new PolicyView(cleared, false);
  }

  /**
   * @param organizationId organización del pedido
   * @param function función
   * @return el historial, del más nuevo al más viejo
   */
  @Transactional(readOnly = true)
  public List<FunctionPolicyHistoryEntry> history(UUID organizationId, ModelFunction function) {
    requireManaged(function);
    List<FunctionPolicyHistoryEntry> entries = new ArrayList<>(history.list(organizationId, function));
    java.util.Collections.reverse(entries);
    return entries;
  }

  /** Cuándo se pidió, desde cuándo rige y si rige ya. */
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
        history.append(entry(current, PolicyHistoryAction.CANCELLED, current.mode(), replaced.mode(),
            replaced.effectiveAt(), actor, supersededReason(change.reason())));
      }
      history.append(entry(saved, PolicyHistoryAction.CHANGED, current.mode(), mode, now, actor, change.reason()));
      return new PolicyView(saved, false);
    }
    if (replaced != null) {
      history.append(entry(current, PolicyHistoryAction.CANCELLED, current.mode(), replaced.mode(),
          replaced.effectiveAt(), actor, supersededReason(change.reason())));
    }
    FunctionAvailabilityPolicy scheduled = policies.schedulePending(organizationId, current.function(),
        new PendingModeChange(mode, effective, actor, now), saved.version());
    history.append(entry(scheduled, PolicyHistoryAction.SCHEDULED, current.mode(), mode, effective, actor,
        change.reason()));
    return new PolicyView(scheduled, false);
  }

  private static FunctionAvailabilityPolicy target(FunctionAvailabilityPolicy current, Change change, UUID actor,
      boolean immediate) {
    int hold = change.aiHoldHours() == null ? current.aiHoldHours() : change.aiHoldHours();
    // Si no rige ya (TEACHER_KEY_ONLY u OFF con fecha futura) queda como pendiente.
    FunctionMode stored = change.mode() != null && immediate ? change.mode() : current.mode();
    try {
      return new FunctionAvailabilityPolicy(current.organizationId(), current.function(), stored,
          change.fallbackToOrganization(), change.fallbackCapUsd(), change.fallbackCapPeriod(), hold, null,
          current.version(), actor, null);
    } catch (IllegalArgumentException invalid) {
      throw invalid(invalid.getMessage(), Map.of());
    }
  }

  private static void validate(ModelFunction function, Change change) {
    if (function == ModelFunction.AGENT && change.mode() != null) {
      throw invalid("AGENT no tiene modo propio: hereda el del TUTOR", Map.of("field", "mode"));
    }
    if (function != ModelFunction.AGENT && change.mode() == null) {
      throw invalid("El modo es obligatorio", Map.of("field", "mode"));
    }
    if (change.reason() == null || change.reason().isBlank()) {
      throw invalid("El motivo es obligatorio", Map.of("field", "reason"));
    }
    requireReasonLength(change.reason());
    if (change.aiHoldHours() != null && (change.aiHoldHours() <= 0 || change.aiHoldHours() > MAX_AI_HOLD_HOURS)) {
      throw invalid("Las horas de retención van de 1 a " + MAX_AI_HOLD_HOURS, Map.of("field", "ai_hold_hours"));
    }
    BigDecimal cap = change.fallbackCapUsd();
    if (cap != null && (cap.compareTo(MAX_CAP_USD) > 0 || cap.stripTrailingZeros().scale() > CAP_SCALE)) {
      throw invalid("El tope de respaldo excede lo que se puede guardar", Map.of("field", "fallback_cap_usd"));
    }
  }

  private static void requireReasonLength(String reason) {
    if (reason.strip().length() > FunctionPolicyHistoryEntry.MAX_REASON_LENGTH) {
      throw invalid("El motivo admite hasta " + FunctionPolicyHistoryEntry.MAX_REASON_LENGTH + " caracteres",
          Map.of("field", "reason"));
    }
  }

  /** Decisión 4: apagar o limitar el moderador deja tutor y agente bloqueados. */
  private static void requireAcknowledged(ModelFunction function, Change change) {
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
        effectiveAt, actor, reason.strip(), null);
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
          Map.of("function", function.name()));
    }
  }

  private static CodedException invalid(
      String detail, Map<String, Object> params) {
    return new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_INVALID, detail, params);
  }

  private static CodedException staleVersion(
      ModelFunction function, int version) {
    return new CodedException(CatalogCodes.CONFLICT, "La política cambió: recargá y volvé a intentar",
        Map.of("function", function.name(), "version", version));
  }
}
