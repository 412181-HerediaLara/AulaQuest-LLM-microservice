package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Case;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Served;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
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

/** Tabla de verdad de hoy del GENERATOR: la key personal del docente que pidió se prueba antes que {@code enabled}. */
class GeneratorAvailabilityTruthTableTest {
  private static final UUID COURSE = UUID.randomUUID();

  @TestFactory
  List<DynamicTest> theGeneratorServesWhatTheCurrentCodeServes() {
    var tests = new ArrayList<DynamicTest>();
    for (Case scenario : PolicyTruthTable.cases()) {
      tests.add(DynamicTest.dynamicTest("GENERATOR | " + scenario, () -> check(scenario)));
    }
    return tests;
  }

  private void check(Case scenario) {
    var served = new AtomicReference<String>();
    var adapter = mock(ModelInvocationPort.class);
    when(adapter.invoke(any(ResolvedModelInvocation.class))).thenAnswer(call -> {
      ResolvedModelInvocation invocation = call.getArgument(0);
      served.set(invocation.modelId());
      return new ModelInvocationResult("{}", "fake", invocation.modelId(), 3, 2);
    });
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "Fake", PolicyTruthTable.ORG_MODEL, "1", "ENABLED");
    var configs = mock(FunctionModelConfigRepository.class);
    // El repositorio real devuelve la fila del curso si existe; si no, la global.
    when(configs.find(ModelFunction.GENERATOR, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(org.id(), scenario.enabled())));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var model = new GatewayQuestionModel(configs, deployments, adapter, GatewayExecutor.disabled(),
        Duration.ofSeconds(2)).withPersonalKeys(PolicyTruthTable.routing(scenario.key(), PersonalKeyUse.GENERATOR, COURSE));

    Served actual;
    try {
      AiCallScope.with(new AiCallAttribution(AiCallDomain.GENERATOR, COURSE, UUID.randomUUID()),
          () -> model.ask("sistema", "pedido"));
      actual = PolicyTruthTable.PERSONAL_MODEL.equals(served.get()) ? Served.PERSONAL : Served.ORGANIZATION;
    } catch (IllegalStateException refused) {
      assertThat(served.get()).isNull();
      actual = Served.REFUSED;
    }

    assertThat(actual).as(scenario.toString()).isEqualTo(scenario.expected(true));
  }
}
