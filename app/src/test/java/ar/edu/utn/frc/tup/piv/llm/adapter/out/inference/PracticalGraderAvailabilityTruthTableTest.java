package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceProviderRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Case;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Served;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/** Tabla de verdad de hoy del PRACTICAL_GRADER: la key personal se prueba antes que {@code enabled}, y la
 * disponibilidad que ve el solicitante (available/ready) mira solo la función de la organización. */
class PracticalGraderAvailabilityTruthTableTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final InferenceKey KEY = new InferenceKey("practical-challenge-service", COURSE, UUID.randomUUID());
  private static final InferenceOperation.Payload PAYLOAD =
      new InferenceOperation.Payload("system", "user", "{}", BigDecimal.ZERO);

  @TestFactory
  List<DynamicTest> thePracticalGraderServesWhatTheCurrentCodeServes() {
    var tests = new ArrayList<DynamicTest>();
    for (Case scenario : PolicyTruthTable.cases()) {
      tests.add(DynamicTest.dynamicTest("PRACTICAL_GRADER | " + scenario, () -> check(scenario)));
    }
    return tests;
  }

  private void check(Case scenario) {
    var served = new AtomicReference<String>();
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", PolicyTruthTable.ORG_MODEL, "v1", "ENABLED");
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(org.id(), scenario.enabled())));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var usage = mock(GatewayUsageLog.class);
    when(usage.costOf(eq("fake"), any(), anyInt(), anyInt())).thenReturn(new BigDecimal("0.01"));
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      GatewayExecutor.Spec<?> spec = call.getArgument(0);
      served.set(spec.target().model());
      return new ModelInvocationResult("{}", "fake", spec.target().model(), 3, 2);
    });
    var model = new GatewayPracticalGraderModel(configs, deployments, mock(ModelInvocationPort.class), executor,
        usage, new PracticalInferenceLimits(10, Duration.ofSeconds(5)));
    model.setPersonalKeys(PolicyTruthTable.routing(scenario.key(), PersonalKeyUse.PRACTICAL_GRADER, COURSE));

    Served actual;
    try {
      model.invoke(KEY, PAYLOAD);
      actual = PolicyTruthTable.PERSONAL_MODEL.equals(served.get()) ? Served.PERSONAL : Served.ORGANIZATION;
    } catch (InferenceProviderRejectedException refused) {
      assertThat(served.get()).isNull();
      actual = Served.REFUSED;
    }

    assertThat(actual).as(scenario.toString()).isEqualTo(scenario.expected(true));
    // Lo que ve el solicitante antes de enviar el trabajo no mira la key personal.
    assertThat(model.available(COURSE)).as("available " + scenario).isEqualTo(scenario.enabled());
  }

  /** Una falla del proveedor con la key personal cae al modelo del curso; un timeout es resultado incierto y no cae. */
  @TestFactory
  List<DynamicTest> aFailingPersonalCallFollowsTheCurrentFallbackRules() {
    return List.of(
        DynamicTest.dynamicTest("PRACTICAL_GRADER | error del proveedor", () -> {
          var served = failing(new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException("X", "la key falló", null,
              ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure.http(401)));
          assertThat(served).isEqualTo(PolicyTruthTable.ORG_MODEL);
        }),
        DynamicTest.dynamicTest("PRACTICAL_GRADER | timeout", () -> {
          org.assertj.core.api.Assertions.assertThatThrownBy(() -> failing(
              new ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException("timeout")))
              .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException.class);
        }));
  }

  private String failing(RuntimeException failure) {
    var served = new AtomicReference<String>();
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "FAKE", PolicyTruthTable.ORG_MODEL, "v1", "ENABLED");
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(org.id(), true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var usage = mock(GatewayUsageLog.class);
    when(usage.costOf(eq("fake"), any(), anyInt(), anyInt())).thenReturn(new BigDecimal("0.01"));
    var executor = mock(GatewayExecutor.class);
    when(executor.run(any())).thenAnswer(call -> {
      GatewayExecutor.Spec<?> spec = call.getArgument(0);
      if (spec.target().credentialId() != null) {
        throw failure;
      }
      served.set(spec.target().model());
      return new ModelInvocationResult("{}", "fake", spec.target().model(), 3, 2);
    });
    var model = new GatewayPracticalGraderModel(configs, deployments, mock(ModelInvocationPort.class), executor,
        usage, new PracticalInferenceLimits(10, Duration.ofSeconds(5)));
    model.setPersonalKeys(PolicyTruthTable.routing(PolicyTruthTable.Key.PRESENT, PersonalKeyUse.PRACTICAL_GRADER, COURSE));
    model.invoke(KEY, PAYLOAD);
    return served.get();
  }
}
