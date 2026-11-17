package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialEconomicAvailabilityPort.Suspension;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.RuntimeChain;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Activation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyActivationPort.Model;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Reason;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Source;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Status;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Tabla de verdad de la fase 2 del plan de modos por función (ADR-032), algoritmo 1-9 de "Resolución única":
 * modo × respaldo (con y sin tope) × estado de la key × tope por alumno × dependencia del moderador × política propia del
 * agente × uso de key contra función × vigencia del cambio pendiente × override del curso. El oráculo es independiente
 * del resolver. Los casos sin fila de política tienen que dar lo mismo que las tablas de la fase 1b. */
class FunctionPolicyTruthTableTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");
  private static final Instant END_OF_MONTH = Instant.parse("2026-12-01T00:00:00Z");
  private static final UUID ORG_DEPLOYMENT = UUID.randomUUID();

  /** Una llamada: qué función, qué política manda y qué key personal se busca. */
  private enum Route {
    TUTOR(ModelFunction.TUTOR, ModelFunction.TUTOR, PersonalKeyUse.TUTOR, AiCallDomain.TUTOR, true, true, false, true),
    AGENT_INHERITING_TUTOR(ModelFunction.TUTOR, ModelFunction.TUTOR, PersonalKeyUse.AGENT, AiCallDomain.AGENT, false,
        true, false, true),
    AGENT(ModelFunction.AGENT, ModelFunction.AGENT, PersonalKeyUse.AGENT, AiCallDomain.AGENT, false, true, false,
        true),
    MODERATOR(ModelFunction.MODERATOR, ModelFunction.MODERATOR, PersonalKeyUse.MODERATOR, AiCallDomain.TUTOR, false,
        false, false, true),
    AUTHORING(ModelFunction.AUTHORING, ModelFunction.AUTHORING, PersonalKeyUse.AUTHORING, AiCallDomain.AUTHORING,
        false, false, false, false),
    PRACTICAL_GRADER(ModelFunction.PRACTICAL_GRADER, ModelFunction.PRACTICAL_GRADER, PersonalKeyUse.PRACTICAL_GRADER,
        AiCallDomain.PRACTICAL_GRADER, false, false, false, false),
    OPEN_ANSWER_GRADER_WITH_EVALUATOR_KEY(ModelFunction.OPEN_ANSWER_GRADER, ModelFunction.OPEN_ANSWER_GRADER,
        PersonalKeyUse.EVALUATOR, AiCallDomain.OPEN_ANSWER_GRADER, false, false, true, false),
    EVALUATOR(ModelFunction.EVALUATOR, ModelFunction.EVALUATOR, PersonalKeyUse.EVALUATOR, AiCallDomain.EVALUATOR,
        false, false, true, true),
    GENERATOR(ModelFunction.GENERATOR, ModelFunction.GENERATOR, PersonalKeyUse.GENERATOR, AiCallDomain.GENERATOR,
        false, false, false, false),
    EMBEDDING(ModelFunction.EMBEDDING, ModelFunction.EMBEDDING, null, AiCallDomain.TUTOR, false, false, true, false);

    private final ModelFunction function;
    private final ModelFunction policyFunction;
    private final PersonalKeyUse use;
    private final AiCallDomain domain;
    private final boolean chain;
    private final boolean dependsOnModerator;
    private final boolean sameModelFallback;
    private final boolean carriesStudent;

    Route(ModelFunction function, ModelFunction policyFunction, PersonalKeyUse use, AiCallDomain domain,
        boolean chain, boolean dependsOnModerator, boolean sameModelFallback, boolean carriesStudent) {
      this.function = function;
      this.policyFunction = policyFunction;
      this.use = use;
      this.domain = domain;
      this.chain = chain;
      this.dependsOnModerator = dependsOnModerator;
      this.sameModelFallback = sameModelFallback;
      this.carriesStudent = carriesStudent;
    }
  }

  private enum Row { NONE, ORGANIZATION, TEACHER_KEY_ONLY, OFF }

  private enum Fallback { NO, YES, CAP_WITH_ROOM, CAP_EXHAUSTED }

  private enum Key { ABSENT, USABLE, SUSPENDED, NO_BALANCE, OTHER_ORGANIZATION }

  private enum Pending { NONE, DUE_OFF, DUE_TEACHER_KEY_ONLY, FUTURE_OFF }

  private record Case(Route route, Row row, Fallback fallback, Key key, boolean studentCapReached,
      boolean moderatorDown, Pending pending, boolean courseDisabled, boolean sameModel) {
    @Override
    public String toString() {
      return route + " row=" + row + " fb=" + fallback + " key=" + key + " studentCap=" + studentCapReached
          + " moderatorDown=" + moderatorDown + " pending=" + pending + " courseDisabled=" + courseDisabled
          + " sameModel=" + sameModel;
    }
  }

  private record Expected(Status status, Source primary, Source secondary, Reason reason, ModelFunction dependency,
      RoutingReason routing, boolean retryAfter) { }

  @TestFactory
  List<DynamicTest> theResolverFollowsTheAlgorithmForEveryCombination() {
    var tests = new ArrayList<DynamicTest>();
    for (Case scenario : cases()) {
      tests.add(DynamicTest.dynamicTest(scenario.toString(), () -> check(scenario)));
    }
    return tests;
  }

  @Test
  void socialModerationIsAlwaysServedByTheOrganizationWithoutReadingAnyPolicy() {
    var policies = mock(FunctionPolicyPort.class);
    var resolver = new FunctionAvailabilityResolver(null, context(policies, mock(PersonalKeyOrganization.class),
        mock(FallbackSpendPort.class), mock(ModelDeploymentPort.class)));
    var config = new FunctionModelConfiguration(ORG_DEPLOYMENT, true);
    var decision = AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, COURSE, STUDENT),
        () -> resolver.decide(FunctionAvailabilityResolver.query(ModelFunction.SOCIAL_MODERATION, null,
            () -> Optional.of(config))));
    assertThat(decision.status()).isEqualTo(Status.AVAILABLE);
    assertThat(decision.primary()).isEqualTo(Source.ORGANIZATION);
    assertThat(decision.effectiveMode()).isEqualTo(FunctionMode.ORGANIZATION);
    verifyNoInteractions(policies);
  }

  private static List<Case> cases() {
    var all = new ArrayList<Case>();
    for (Route route : Route.values()) {
      for (Row row : Row.values()) {
        for (Fallback fallback : Fallback.values()) {
          if (row == Row.NONE && fallback != Fallback.YES || row == Row.OFF && fallback != Fallback.YES) {
            continue;
          }
          for (Key key : Key.values()) {
            if (route.use == null && key != Key.ABSENT) {
              continue;
            }
            for (boolean studentCap : new boolean[] {false, true}) {
              if (studentCap && (!route.carriesStudent || key != Key.USABLE)) {
                continue;
              }
              for (boolean moderatorDown : new boolean[] {false, true}) {
                if (moderatorDown && !route.dependsOnModerator) {
                  continue;
                }
                for (Pending pending : Pending.values()) {
                  if (pending != Pending.NONE && (row == Row.OFF || row == Row.NONE)) {
                    continue;
                  }
                  for (boolean sameModel : new boolean[] {true, false}) {
                    if (!sameModel && (!route.sameModelFallback || key == Key.ABSENT)) {
                      continue;
                    }
                    all.add(new Case(route, row, fallback, key, studentCap, moderatorDown, pending, false, sameModel));
                  }
                }
              }
            }
          }
        }
      }
    }
    // Un override de curso apagado corta antes que todo lo demás (C5).
    for (Route route : Route.values()) {
      for (Key key : Key.values()) {
        if (route.use == null && key != Key.ABSENT) {
          continue;
        }
        all.add(new Case(route, Row.ORGANIZATION, Fallback.YES, key, false, route.dependsOnModerator, Pending.NONE,
            true, true));
      }
    }
    return all;
  }

  // ---- oráculo, directo del algoritmo del plan ----

  private static Expected expected(Case c) {
    var result = decide(c);
    boolean degrades = c.route == Route.EMBEDDING && result.status() == Status.UNAVAILABLE;
    return degrades ? new Expected(Status.DEGRADED, result.primary(), result.secondary(), result.reason(),
        result.dependency(), result.routing(), result.retryAfter()) : result;
  }

  private static Expected decide(Case c) {
    if (c.courseDisabled() && c.route().chain) {
      return unavailable(Reason.FUNCTION_OFF, false);
    }
    boolean organizationServes = !c.courseDisabled();
    if (c.route().dependsOnModerator && c.moderatorDown()) {
      return new Expected(Status.UNAVAILABLE, Source.NONE, Source.NONE, Reason.DEPENDENCY, ModelFunction.MODERATOR,
          null, false);
    }
    var mode = effectiveMode(c);
    if (mode == FunctionMode.OFF) {
      return unavailable(Reason.FUNCTION_OFF, false);
    }
    boolean fallbackEnabled = c.row() == Row.NONE ? c.route().policyFunction != ModelFunction.GENERATOR
        : c.fallback() != Fallback.NO;
    boolean capExhausted = c.fallback() == Fallback.CAP_EXHAUSTED;
    // Sin fila rige lo de siempre (tablas de la fase 1b): cae aunque el modelo difiera.
    boolean modelOk = !c.route().sameModelFallback || c.row() == Row.NONE || c.sameModel();
    boolean fallbackAllowed = fallbackEnabled && !capExhausted && modelOk && organizationServes;
    boolean activation = c.key() != Key.ABSENT && c.key() != Key.OTHER_ORGANIZATION;
    if (!activation) {
      return mode == FunctionMode.TEACHER_KEY_ONLY ? unavailable(Reason.REQUIRES_TEACHER_KEY, false)
          : organizationServes ? new Expected(Status.AVAILABLE, Source.ORGANIZATION, Source.NONE, null, null,
              RoutingReason.ORG, false) : unavailable(Reason.FUNCTION_OFF, false);
    }
    boolean studentCap = c.studentCapReached() && c.route().carriesStudent;
    if (c.key() == Key.USABLE && !studentCap) {
      return new Expected(Status.AVAILABLE, Source.PERSONAL, fallbackAllowed ? Source.ORGANIZATION : Source.NONE,
          null, null, RoutingReason.PERSONAL, false);
    }
    if (c.row() == Row.NONE) {
      // Sin fila rige lo de siempre: la key que no sirve se salta y sirve la organización.
      return organizationServes ? new Expected(Status.AVAILABLE, Source.ORGANIZATION, Source.NONE, null, null,
          RoutingReason.ORG_FALLBACK, false) : unavailable(Reason.FUNCTION_OFF, false);
    }
    if (fallbackAllowed) {
      return new Expected(Status.AVAILABLE, Source.ORGANIZATION, Source.NONE, null, null, RoutingReason.ORG_FALLBACK,
          false);
    }
    if (fallbackEnabled && modelOk && organizationServes && capExhausted) {
      return unavailable(Reason.FALLBACK_CAP, true);
    }
    return switch (c.key()) {
      case SUSPENDED -> unavailable(Reason.KEY_SUSPENDED, true);
      case NO_BALANCE -> unavailable(Reason.KEY_NO_BALANCE, true);
      default -> unavailable(Reason.STUDENT_CAP, false);
    };
  }

  private static FunctionMode effectiveMode(Case c) {
    return switch (c.pending()) {
      case DUE_OFF -> FunctionMode.OFF;
      case DUE_TEACHER_KEY_ONLY -> FunctionMode.TEACHER_KEY_ONLY;
      default -> switch (c.row()) {
        case TEACHER_KEY_ONLY -> FunctionMode.TEACHER_KEY_ONLY;
        case OFF -> FunctionMode.OFF;
        default -> FunctionMode.ORGANIZATION;
      };
    };
  }

  private static Expected unavailable(Reason reason, boolean retryAfter) {
    return new Expected(Status.UNAVAILABLE, Source.NONE, Source.NONE, reason, null, null, retryAfter);
  }

  // ---- armado del escenario con el resolver real ----

  private void check(Case c) {
    var policies = mock(FunctionPolicyPort.class);
    registerPolicy(policies, c);
    var resolver = new FunctionAvailabilityResolver(routing(c), context(policies, organizations(c),
        spend(c), deployments(c)));
    var attribution = new AiCallAttribution(c.route().domain, COURSE,
        c.route() == Route.GENERATOR ? ACTOR : c.route().carriesStudent ? STUDENT : null);
    var decision = AiCallScope.with(attribution, () -> resolver.decide(query(c)));
    var expected = expected(c);

    assertThat(decision.status()).as("status").isEqualTo(expected.status());
    assertThat(decision.primary()).as("primary").isEqualTo(expected.primary());
    assertThat(decision.secondary()).as("secondary").isEqualTo(expected.secondary());
    assertThat(decision.reason()).as("reason").isEqualTo(expected.reason());
    assertThat(decision.dependency()).as("dependency").isEqualTo(expected.dependency());
    assertThat(decision.routingReason()).as("routingReason").isEqualTo(expected.routing());
    assertThat(decision.retryAfter()).as("retryAfter").isEqualTo(expected.retryAfter() ? retryAfterOf(expected) : null);
    if (expected.primary() == Source.PERSONAL) {
      assertThat(decision.personalOrNull()).isNotNull();
    }
    if (c.row() != Row.NONE || c.pending() != Pending.NONE) {
      assertThat(decision.effectiveMode()).as("effectiveMode").isEqualTo(effectiveMode(c));
    }
    if (c.pending() == Pending.FUTURE_OFF) {
      assertThat(decision.pending()).as("pending").isPresent();
      assertThat(decision.pending().orElseThrow().mode()).isEqualTo(FunctionMode.OFF);
    }
  }

  private static Instant retryAfterOf(Expected expected) {
    return expected.reason() == Reason.FALLBACK_CAP ? END_OF_MONTH : NOW.plus(Duration.ofMinutes(10));
  }

  private static void registerPolicy(FunctionPolicyPort policies, Case c) {
    when(policies.find(any(), any())).thenReturn(Optional.empty());
    if (c.row() != Row.NONE) {
      var mode = switch (c.row()) {
        case TEACHER_KEY_ONLY -> FunctionMode.TEACHER_KEY_ONLY;
        case OFF -> FunctionMode.OFF;
        default -> FunctionMode.ORGANIZATION;
      };
      boolean capped = c.fallback() == Fallback.CAP_WITH_ROOM || c.fallback() == Fallback.CAP_EXHAUSTED;
      PendingModeChange pending = switch (c.pending()) {
        case NONE -> null;
        case DUE_OFF -> new PendingModeChange(FunctionMode.OFF, NOW.minusSeconds(1), ACTOR, NOW.minusSeconds(3600));
        case DUE_TEACHER_KEY_ONLY ->
            new PendingModeChange(FunctionMode.TEACHER_KEY_ONLY, NOW, ACTOR, NOW.minusSeconds(3600));
        case FUTURE_OFF -> new PendingModeChange(FunctionMode.OFF, NOW.plusSeconds(3600), ACTOR, NOW);
      };
      var policy = new FunctionAvailabilityPolicy(ORG, c.route().policyFunction, mode, c.fallback() != Fallback.NO,
          capped ? new BigDecimal("5.00") : null, capped ? FallbackCapPeriod.MONTH : null, 72, pending, 1, ACTOR, NOW);
      when(policies.find(ORG, c.route().policyFunction)).thenReturn(Optional.of(policy));
    }
    if (c.moderatorDown()) {
      var moderator = new FunctionAvailabilityPolicy(ORG, ModelFunction.MODERATOR, FunctionMode.OFF, true, null, null,
          72, null, 1, ACTOR, NOW);
      when(policies.find(ORG, ModelFunction.MODERATOR)).thenReturn(Optional.of(moderator));
    }
  }

  private static PersonalKeyRouting routing(Case c) {
    var activations = mock(PersonalKeyActivationPort.class);
    if (c.route().use != null && c.key() != Key.ABSENT) {
      var model = new Model(new ModelDeploymentSummary(UUID.randomUUID(), "fake", PolicyTruthTable.PERSONAL_MODEL,
          "1", "ENABLED"), false, PolicyTruthTable.CREDENTIAL, "Mi key", "ACTIVE", PolicyTruthTable.TEACHER);
      when(activations.find(eq(COURSE), eq(c.route().use), any())).thenReturn(Optional.of(
          new Activation(PolicyTruthTable.TEACHER, COURSE, c.route().use, model, NOW)));
    }
    when(activations.studentAllocation(eq(COURSE), any())).thenReturn(Optional.of(BigDecimal.ONE));
    when(activations.personalKeySpend(eq(COURSE), any()))
        .thenReturn(c.studentCapReached() ? BigDecimal.ONE : BigDecimal.ZERO);
    var routing = new PersonalKeyRouting(activations, organizations(c));
    var availability = mock(CredentialEconomicAvailability.class);
    boolean down = c.key() == Key.SUSPENDED || c.key() == Key.NO_BALANCE;
    when(availability.permitsPersonal(any())).thenReturn(!down);
    when(availability.suspensionOf(any())).thenReturn(down ? Optional.of(new Suspension(UUID.randomUUID(),
        c.key() == Key.NO_BALANCE ? "PROVIDER_ECONOMIC_QUOTA" : "REPEATED_FAILURES", NOW.minusSeconds(60),
        NOW.plus(Duration.ofMinutes(10)))) : Optional.empty());
    routing.setAvailability(availability);
    var equivalence = mock(EvaluatorModelEquivalence.class);
    when(equivalence.sameAsActive(any(), any())).thenReturn(true);
    routing.setEquivalence(equivalence);
    return routing;
  }

  private static PersonalKeyOrganization organizations(Case c) {
    var organization = mock(PersonalKeyOrganization.class);
    when(organization.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    when(organization.credentialInCourseOrganization(any(), any())).thenReturn(c.key() != Key.OTHER_ORGANIZATION);
    return organization;
  }

  private static FallbackSpendPort spend(Case c) {
    var spend = mock(FallbackSpendPort.class);
    when(spend.available(any(), any()))
        .thenReturn(c.fallback() == Fallback.CAP_EXHAUSTED ? BigDecimal.ZERO : new BigDecimal("2.50"));
    return spend;
  }

  private static ModelDeploymentPort deployments(Case c) {
    var deployments = mock(ModelDeploymentPort.class);
    when(deployments.byId(ORG_DEPLOYMENT)).thenReturn(Optional.of(new ModelDeploymentSummary(ORG_DEPLOYMENT, "fake",
        c.sameModel() ? PolicyTruthTable.PERSONAL_MODEL : PolicyTruthTable.ORG_MODEL, "1", "ENABLED")));
    return deployments;
  }

  private static FunctionPolicyContext context(FunctionPolicyPort policies, PersonalKeyOrganization organizations,
      FallbackSpendPort spend, ModelDeploymentPort deployments) {
    return new FunctionPolicyContext(policies, organizations, spend, deployments,
        Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static FunctionAvailabilityResolver.Query query(Case c) {
    boolean enabled = !c.courseDisabled();
    if (c.route().chain) {
      var deployment = new ModelDeploymentSummary(ORG_DEPLOYMENT, "fake", PolicyTruthTable.ORG_MODEL, "1", "ENABLED");
      return FunctionAvailabilityResolver.chainQuery(c.route().function, c.route().use, () -> new RuntimeChain(
          c.route().function, enabled, List.of(new ModelCandidate(0, deployment, UUID.randomUUID()))));
    }
    return FunctionAvailabilityResolver.query(c.route().function, c.route().use,
        () -> Optional.of(new FunctionModelConfiguration(ORG_DEPLOYMENT, enabled)));
  }

  // ---- desvío W1b: el agente de código sin key del docente sí cae a la organización ----

  @Test
  void codeAgentUnderTeacherKeyOnlyWithoutAKeyFallsBackToTheOrganization() {
    var decision = decideWithoutKeys(ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, true,
        new BigDecimal("5.00"), new BigDecimal("2.50"));

    assertThat(decision.status()).isEqualTo(Status.AVAILABLE);
    assertThat(decision.primary()).isEqualTo(Source.ORGANIZATION);
    assertThat(decision.secondary()).isEqualTo(Source.NONE);
    assertThat(decision.reason()).isNull();
    assertThat(decision.routingReason()).isEqualTo(RoutingReason.ORG_FALLBACK);
    assertThat(decision.effectiveMode()).isEqualTo(FunctionMode.TEACHER_KEY_ONLY);
    assertThat(decision.cap()).isNotNull();
    assertThat(decision.cap().usd()).isEqualByComparingTo("5.00");
  }

  @Test
  void codeAgentUnderTeacherKeyOnlyWithoutFallbackStillRequiresTheTeacherKey() {
    var decision = decideWithoutKeys(ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, false, null,
        BigDecimal.ZERO);

    assertThat(decision.status()).isEqualTo(Status.UNAVAILABLE);
    assertThat(decision.reason()).isEqualTo(Reason.REQUIRES_TEACHER_KEY);
    assertThat(decision.byPolicy()).isTrue();
    assertThatThrownBy(decision::requireServable).isInstanceOf(FunctionUnavailableException.class);
  }

  @Test
  void codeAgentUnderTeacherKeyOnlyStopsWhenTheFallbackCapHasNoRoom() {
    var decision = decideWithoutKeys(ModelFunction.CODE_AGENT, FunctionMode.TEACHER_KEY_ONLY, true,
        new BigDecimal("5.00"), BigDecimal.ZERO);

    assertThat(decision.status()).isEqualTo(Status.UNAVAILABLE);
    assertThat(decision.reason()).isEqualTo(Reason.FALLBACK_CAP);
    assertThat(decision.cap().usd()).isEqualByComparingTo("5.00");
    assertThat(decision.retryAfter()).isEqualTo(END_OF_MONTH);
  }

  @Test
  void tutorUnderTeacherKeyOnlyWithoutAKeyNeverFallsBackToTheOrganization() {
    var decision = decideWithoutKeys(ModelFunction.TUTOR, FunctionMode.TEACHER_KEY_ONLY, true,
        new BigDecimal("5.00"), new BigDecimal("2.50"));

    assertThat(decision.status()).isEqualTo(Status.UNAVAILABLE);
    assertThat(decision.reason()).isEqualTo(Reason.REQUIRES_TEACHER_KEY);
    assertThat(decision.byPolicy()).isTrue();
  }

  // Sin activaciones ni override de curso: la función solo puede salir por la
  // organización y en el modo pedido.
  private static FunctionAvailabilityResolver.Decision decideWithoutKeys(ModelFunction function, FunctionMode mode,
      boolean fallback, BigDecimal capUsd, BigDecimal capRoom) {
    var policies = mock(FunctionPolicyPort.class);
    when(policies.find(any(), any())).thenReturn(Optional.empty());
    when(policies.find(ORG, function)).thenReturn(Optional.of(new FunctionAvailabilityPolicy(ORG, function, mode,
        fallback, capUsd, capUsd == null ? null : FallbackCapPeriod.MONTH, 72, null, 1, ACTOR, NOW)));
    var spend = mock(FallbackSpendPort.class);
    when(spend.available(any(), any())).thenReturn(capRoom);
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    var resolver = new FunctionAvailabilityResolver(
        new PersonalKeyRouting(mock(PersonalKeyActivationPort.class), organizations),
        context(policies, organizations, spend, mock(ModelDeploymentPort.class)));
    var deployment = new ModelDeploymentSummary(ORG_DEPLOYMENT, "fake", PolicyTruthTable.ORG_MODEL, "1", "ENABLED");
    var chain = new RuntimeChain(function, true, List.of(new ModelCandidate(0, deployment, UUID.randomUUID())));
    boolean codeAgent = function == ModelFunction.CODE_AGENT;
    var query = FunctionAvailabilityResolver.chainQuery(function,
        codeAgent ? PersonalKeyUse.CODE_AGENT : PersonalKeyUse.TUTOR, () -> chain);
    var attribution = new AiCallAttribution(codeAgent ? AiCallDomain.ASSISTANT : AiCallDomain.TUTOR, COURSE,
        STUDENT);
    return AiCallScope.with(attribution, () -> resolver.decide(query));
  }
}
