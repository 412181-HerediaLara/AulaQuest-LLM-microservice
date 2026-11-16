package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Case;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.CourseOverride;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Served;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/** Tabla de verdad de hoy para lo que sale por {@link ModelInvocationService#invoke}: TUTOR (cadena), MODERATOR,
 * AUTHORING, EVALUATOR y AGENT (propio y heredado del tutor) contra activación presente, ausente o suspendida,
 * {@code function_model_config.enabled} y el override del curso. Fija el comportamiento actual: la key personal se
 * prueba antes que {@code enabled} salvo en la cadena del tutor, que corta primero. */
class ModelInvocationAvailabilityTruthTableTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final String SCORES = "{\"clarity\":80,\"justification\":{\"clarity\":\"bien\"},\"confidence\":0.9}";

  /** @param name nombre en el reporte
   * @param function función con la que se invoca
   * @param domain dominio de la llamada
   * @param use uso de key personal que la sirve
   * @param reply texto que devuelve el proveedor
   * @param scoreKeys claves esperadas de la respuesta, o {@code null}
   * @param personalFirst si la key personal se prueba antes que {@code enabled}
   * @param chain si la llamada pasa por la cadena del tutor */
  private record Route(String name, ModelFunction function, AiCallDomain domain, PersonalKeyUse use, String reply,
      List<String> scoreKeys, boolean personalFirst, boolean chain) { }

  private static final List<Route> ROUTES = List.of(
      new Route("TUTOR", ModelFunction.TUTOR, AiCallDomain.TUTOR, PersonalKeyUse.TUTOR, "respuesta", null,
          false, true),
      new Route("MODERATOR", ModelFunction.MODERATOR, AiCallDomain.TUTOR, PersonalKeyUse.MODERATOR,
          "{\"intent\":\"legitimate\"}", null, true, false),
      new Route("AUTHORING", ModelFunction.AUTHORING, AiCallDomain.AUTHORING, PersonalKeyUse.AUTHORING,
          "{\"files\":[]}", null, true, false),
      new Route("EVALUATOR", ModelFunction.EVALUATOR, AiCallDomain.EVALUATOR, PersonalKeyUse.EVALUATOR, SCORES,
          List.of("clarity"), true, false),
      new Route("AGENT", ModelFunction.AGENT, AiCallDomain.AGENT, PersonalKeyUse.AGENT, "respuesta", null,
          true, false),
      new Route("AGENT heredando TUTOR", ModelFunction.TUTOR, AiCallDomain.AGENT, PersonalKeyUse.AGENT,
          "respuesta", null, true, false));

  @TestFactory
  List<DynamicTest> everyRouteServesWhatTheCurrentCodeServes() {
    var tests = new ArrayList<DynamicTest>();
    for (Route route : ROUTES) {
      for (Case scenario : PolicyTruthTable.cases()) {
        tests.add(DynamicTest.dynamicTest(route.name() + " | " + scenario, () -> check(route, scenario)));
      }
    }
    return tests;
  }

  /** Falla de la llamada con la key personal. */
  private enum Failure { NONE, PROVIDER, TIMEOUT }

  /** La key personal se elige y la llamada falla: un error del proveedor cae a la organización; un timeout o
   * resultado incierto se propaga sin caer (no repite la inferencia con la key de la plataforma). */
  @TestFactory
  List<DynamicTest> aFailingPersonalCallFollowsTheCurrentFallbackRules() {
    var tests = new ArrayList<DynamicTest>();
    var present = new Case(PolicyTruthTable.Key.PRESENT, true, CourseOverride.NONE);
    for (Route route : ROUTES) {
      tests.add(DynamicTest.dynamicTest(route.name() + " | error del proveedor",
          () -> check(route, present, Failure.PROVIDER, Served.ORGANIZATION)));
      tests.add(DynamicTest.dynamicTest(route.name() + " | timeout",
          () -> check(route, present, Failure.TIMEOUT, Served.REFUSED)));
    }
    return tests;
  }

  private void check(Route route, Case scenario) {
    check(route, scenario, Failure.NONE, scenario.expected(route.personalFirst()));
  }

  private void check(Route route, Case scenario, Failure failure, Served expected) {
    var served = new AtomicReference<String>();
    var adapter = mock(ModelInvocationPort.class);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenAnswer(call -> {
      ResolvedModelInvocation invocation = call.getArgument(0);
      if (failure != Failure.NONE && PolicyTruthTable.PERSONAL_MODEL.equals(invocation.modelId())) {
        if (failure == Failure.TIMEOUT && !route.chain()) {
          // Timeout real: el proveedor tarda más que el plazo de la llamada.
          Thread.sleep(1500);
          return new ModelInvocationResult(route.reply(), "fake", invocation.modelId());
        }
        throw failure(route, failure);
      }
      served.set(invocation.modelId());
      return new ModelInvocationResult(route.reply(), "fake", invocation.modelId());
    });
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "openai-compatible", PolicyTruthTable.ORG_MODEL, "1",
        "ENABLED");
    var deployments = mock(ModelDeploymentPort.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var configs = mock(FunctionModelAssignmentPort.class);
    var executor = new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), new GatewayUsageLog());
    ModelInvocationService service;
    if (route.chain()) {
      var chains = mock(ModelCandidateChainPort.class);
      var candidate = new ModelCandidateChainPort.ModelCandidate(0, org, UUID.randomUUID());
      when(chains.loadRuntime(route.function())).thenReturn(
          new ModelCandidateChainPort.RuntimeChain(route.function(), scenario.globalEnabled(), List.of(candidate)));
      when(chains.loadRuntime(route.function(), COURSE)).thenReturn(scenario.override() == CourseOverride.NONE ? null
          : new ModelCandidateChainPort.RuntimeChain(route.function(), scenario.override() == CourseOverride.ENABLED,
              List.of(candidate)));
      var eligibility = mock(CandidateEligibilityService.class);
      when(eligibility.isEligible(any())).thenReturn(true);
      service = ModelInvocationServiceTestFactory.create(configs, deployments, List.of(adapter), executor, chains,
          eligibility);
    } else {
      assign(configs, route.function(), org.id(), scenario);
      service = ModelInvocationServiceTestFactory.create(configs, deployments, List.of(adapter), executor);
    }
    service.setPersonalKeys(PolicyTruthTable.routing(scenario.key(), route.use(), COURSE));

    Served actual = call(service, route, served, failure == Failure.TIMEOUT ? Duration.ofMillis(150) : Duration.ofSeconds(1));

    assertThat(actual).as(route.name() + " | " + scenario + " | " + failure).isEqualTo(expected);
  }

  private static RuntimeException failure(Route route, Failure failure) {
    if (route.chain()) {
      return new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException("synthetic", "safe", null,
          ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.of(failure == Failure.TIMEOUT
              ? ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.TIMEOUT
              : ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.ACCESS_DENIED));
    }
    return failure == Failure.TIMEOUT ? new ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException("timeout")
        : new ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException("vacía");
  }

  private static void assign(FunctionModelAssignmentPort configs, ModelFunction function, UUID deployment,
      Case scenario) {
    var global = new FunctionModelConfiguration(deployment, scenario.globalEnabled());
    when(configs.findConfiguration(function)).thenReturn(Optional.of(global));
    // El repositorio real devuelve la fila del curso si existe; si no, la global.
    when(configs.findConfiguration(function, COURSE)).thenReturn(Optional.of(scenario.override() == CourseOverride.NONE
        ? global : new FunctionModelConfiguration(deployment, scenario.override() == CourseOverride.ENABLED)));
  }

  private static Served call(ModelInvocationService service, Route route, AtomicReference<String> served,
      Duration timeout) {
    var attribution = new AiCallAttribution(route.domain(), COURSE, UUID.randomUUID());
    try {
      AiCallScope.with(attribution, () -> route.scoreKeys() == null
          ? service.invoke(route.function(), "sistema", "pedido", timeout)
          : service.invoke(route.function(), "sistema", "pedido", timeout, route.scoreKeys()));
    } catch (RuntimeException refused) {
      assertThat(served.get()).as("una función cortada no llama a ningún modelo").isNull();
      return Served.REFUSED;
    }
    return PolicyTruthTable.PERSONAL_MODEL.equals(served.get()) ? Served.PERSONAL : Served.ORGANIZATION;
  }
}
