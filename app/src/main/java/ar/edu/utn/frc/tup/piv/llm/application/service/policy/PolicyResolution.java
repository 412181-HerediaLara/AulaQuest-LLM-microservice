package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting.KeyCheck;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Chosen;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Detail;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Outcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.PendingChange;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Query;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Reason;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Source;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Status;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Algoritmo 1-9 de "Resolución única" (ADR-032) para una consulta, con la
 * política de la organización del curso. La política manda sobre la key y la
 * key sobre la organización; los {@code enabled} de la organización, del
 * override del curso y de la cadena del tutor se respetan como hoy. */
final class PolicyResolution {
  /** Resolver que pide la decisión. */
  private final FunctionAvailabilityResolver resolver;
  /** Política, ledger y reloj. */
  private final FunctionPolicyContext policies;
  /** Función y uso consultados. */
  private final Query query;
  /** Llamada en curso. */
  private final AiCallAttribution scope;
  /** Organización del curso, o {@code null} si la llamada no tiene curso. */
  private final UUID organization;
  /** Política de la función consultada. */
  private final FunctionAvailabilityPolicy policy;
  /** Si la regla efectiva pertenece al curso. */
  private final boolean coursePolicy;

  private PolicyResolution(FunctionAvailabilityResolver resolverParam, FunctionPolicyContext policiesParam,
      Query queryParam) {
    this.resolver = resolverParam;
    this.policies = policiesParam;
    this.query = queryParam;
    this.scope = AiCallScope.current();
    this.organization = organizationOf(policiesParam, scope.courseCohortId());
    var selected = policiesParam.selectedPolicy(organization, scope.courseCohortId(), queryParam.function());
    // Un pendiente vencido rige con su modo y su respaldo
    // aunque el worker todavía no lo aplicó.
    this.policy = selected.policy().inForceAt(policiesParam.now());
    this.coursePolicy = selected.course();
  }

  static PolicyResolution of(FunctionAvailabilityResolver resolver, FunctionPolicyContext policies, Query query) {
    return new PolicyResolution(resolver, policies, query);
  }

  private static UUID organizationOf(FunctionPolicyContext policies, UUID course) {
    return course == null ? null : policies.organizationOf(course).orElse(null);
  }

  Decision resolve() {
    var decision = decide();
    boolean degrades = query.function() == ModelFunction.EMBEDDING && decision.unavailable();
    return degrades ? withStatus(decision, Status.DEGRADED) : decision;
  }

  private Decision decide() {
    var now = policies.now();
    var mode = policy.effectiveAt(now).orElse(FunctionMode.ORGANIZATION);
    var pending = Optional.ofNullable(policy.pending()).filter(change -> !change.isDue(now))
        .map(change -> new PendingChange(change.mode(), change.effectiveAt()));
    var base = resolver.organization(query);
    // La cadena del tutor apagada corta antes que cualquier key (como hoy).
    if (query.chain() != null && base.unavailable() && base.reason() == Reason.FUNCTION_OFF) {
      return shaped(base, mode, pending, Detail.NONE, null);
    }
    if (dependsOnModerator() && moderatorUnavailable(now)) {
      return shaped(Decision.unavailable(Reason.DEPENDENCY), mode, pending,
          new Detail(ModelFunction.MODERATOR, null, true), null);
    }
    if (mode == FunctionMode.OFF) {
      return shaped(Decision.unavailable(Reason.FUNCTION_OFF), mode, pending, byPolicy(), null);
    }
    var key = key(query.use(), scope);
    // A key whose model the organization does not admit for grading counts as
    // no usable teacher key.
    if (!key.present() || key.state() == PersonalKeyRouting.KeyState.NOT_ALLOWED) {
      return withoutKey(base, mode, pending);
    }
    return withKey(base, key, mode, pending);
  }

  private Decision withoutKey(Decision base, FunctionMode mode, Optional<PendingChange> pending) {
    if (mode == FunctionMode.TEACHER_KEY_ONLY) {
      if (!codeAgentFallsBackWithoutKey(base)) {
        return shaped(Decision.unavailable(Reason.REQUIRES_TEACHER_KEY), mode, pending, byPolicy(), null);
      }
      // El agente de código sin key del docente sale por la organización con
      // el respaldo habilitado y su tope, o se corta si ya no tiene lugar.
      if (!capHasRoom()) {
        return shaped(Decision.unavailable(Reason.FALLBACK_CAP), mode, pending,
            new Detail(null, null, true, cap()), capReopens());
      }
      return shaped(base, mode, pending, routed(RoutingReason.ORG_FALLBACK, true), null);
    }
    return shaped(base, mode, pending, base.unavailable() ? Detail.NONE : routed(RoutingReason.ORG, false), null);
  }

  // El agente de código es el único que, ya sin key del docente, puede salir
  // por la organización: solo con el respaldo habilitado y si la organización
  // puede servir la función.
  private boolean codeAgentFallsBackWithoutKey(Decision base) {
    return query.function() == ModelFunction.CODE_AGENT && policy.fallbackToOrganization() && !base.unavailable();
  }

  private Decision withKey(Decision base, KeyCheck key, FunctionMode mode, Optional<PendingChange> pending) {
    boolean organizationServes = !base.unavailable();
    boolean sameModel = !sameModelRequired() || sameModel(base, key);
    boolean fallbackOn = policy.fallbackToOrganization() && sameModel && organizationServes;
    boolean room = fallbackOn && capHasRoom();
    if (key.state() == PersonalKeyRouting.KeyState.USABLE) {
      return Decision.of(Status.AVAILABLE, Source.PERSONAL, room ? Source.ORGANIZATION : Source.NONE, null,
          new Outcome(mode, pending, null, new Chosen(Optional.of(key.model()), base.organizationConfig(),
              base.organizationChain()), routed(RoutingReason.PERSONAL, room)));
    }
    if (policy.version() == 0) {
      // Sin fila rige lo de siempre: la key que no sirve se salta y sirve la
      // organización, sin tope ni corte de política.
      return shaped(base, mode, pending,
          organizationServes ? routed(RoutingReason.ORG_FALLBACK, false) : Detail.NONE, null);
    }
    if (room) {
      return shaped(base, mode, pending, routed(RoutingReason.ORG_FALLBACK, true), null);
    }
    if (fallbackOn) {
      return shaped(Decision.unavailable(Reason.FALLBACK_CAP), mode, pending,
          new Detail(null, null, true, cap()), capReopens());
    }
    return switch (key.state()) {
      case SUSPENDED -> shaped(Decision.unavailable(Reason.KEY_SUSPENDED), mode, pending, byPolicy(),
          key.retryAfter());
      case NO_BALANCE -> shaped(Decision.unavailable(Reason.KEY_NO_BALANCE), mode, pending, byPolicy(),
          key.retryAfter());
      default -> shaped(Decision.unavailable(Reason.STUDENT_CAP), mode, pending, byPolicy(), null);
    };
  }

  // Con tope, queda lugar si el ledger tiene saldo; sin tope, siempre.
  private boolean capHasRoom() {
    return organization == null || policies.fallbackHasRoom(policy,
        policies.spendKey(organization, scope.courseCohortId(), policy));
  }

  private Instant capReopens() {
    return policy.fallbackCapPeriod() == null ? null : policies.periodEnd(policy.fallbackCapPeriod());
  }

  // Con política guardada, el evaluador y los embeddings solo caen a la
  // organización con el mismo modelo; sin fila rige lo de siempre.
  private boolean sameModelRequired() {
    return policy.version() > 0
        && (query.use() == PersonalKeyUse.EVALUATOR || query.function() == ModelFunction.EMBEDDING);
  }

  private boolean sameModel(Decision base, KeyCheck key) {
    return base.organizationConfig()
        .flatMap(config -> policies.providerModel(config.modelDeploymentId()))
        .filter(FunctionPolicyContext.providerModel(key.model().deployment())::equals).isPresent();
  }

  private boolean dependsOnModerator() {
    return query.function() == ModelFunction.TUTOR || query.function() == ModelFunction.AGENT;
  }

  // Tutor y agente se bloquean si el clasificador no puede servir (fail closed).
  // Se mira su política y su key; que la organización le haya asignado modelo
  // sigue fallando en la llamada del clasificador, como hoy.
  private boolean moderatorUnavailable(Instant now) {
    var moderator = policies.policy(organization, scope.courseCohortId(), ModelFunction.MODERATOR).inForceAt(now);
    var mode = moderator.effectiveAt(now).orElse(FunctionMode.ORGANIZATION);
    if (mode == FunctionMode.OFF) {
      return true;
    }
    var key = key(PersonalKeyUse.MODERATOR,
        new AiCallAttribution(AiCallDomain.TUTOR, scope.courseCohortId(), scope.userId()));
    if (!key.present()) {
      return mode == FunctionMode.TEACHER_KEY_ONLY;
    }
    return key.state() != PersonalKeyRouting.KeyState.USABLE
        && (!moderator.fallbackToOrganization() || capExhausted(moderator));
  }

  private boolean capExhausted(FunctionAvailabilityPolicy capped) {
    return organization != null && capped.fallbackCapUsd() != null
        && !policies.fallbackHasRoom(capped,
            policies.spendKey(organization, scope.courseCohortId(), capped));
  }

  private KeyCheck key(PersonalKeyUse use, AiCallAttribution attribution) {
    var routing = resolver.routing();
    return routing == null || use == null ? KeyCheck.ABSENT : routing.inspect(use, attribution);
  }

  // El tope se reserva solo si sale por la organización como respaldo.
  private Detail routed(RoutingReason reason, boolean withCap) {
    return new Detail(null, reason, false, withCap ? cap() : null);
  }

  private FunctionAvailabilityResolver.FallbackCap cap() {
    if (organization == null) {
      return null;
    }
    // Sin tope viaja la clave igual (para el aviso), con usd nulo.
    return new FunctionAvailabilityResolver.FallbackCap(
        policies.spendKey(organization, scope.courseCohortId(), policy), policy.fallbackCapUsd(), capReopens());
  }

  private Detail byPolicy() {
    return new Detail(null, null, true, null, coursePolicy);
  }

  private static Decision shaped(Decision decision, FunctionMode mode, Optional<PendingChange> pending, Detail detail,
      Instant retryAfter) {
    return Decision.of(decision.status(), decision.primary(), decision.secondary(), decision.reason(),
        new Outcome(mode, pending, retryAfter, decision.outcome().chosen(), detail));
  }

  private static Decision withStatus(Decision decision, Status status) {
    return Decision.of(status, decision.primary(), decision.secondary(), decision.reason(), decision.outcome());
  }
}
