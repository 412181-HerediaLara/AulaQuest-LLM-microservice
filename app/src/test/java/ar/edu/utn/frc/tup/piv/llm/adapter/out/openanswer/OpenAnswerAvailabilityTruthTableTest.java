package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/** Tabla de verdad de hoy del corrector de abiertas: con modelo propio (OPEN_ANSWER_GRADER) y sin él (sale con
 * EVALUATOR y su key). La key personal se prueba antes que {@code enabled}. */
class OpenAnswerAvailabilityTruthTableTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final String VERDICT =
      "{\"correct\": true, \"score\": 0.8, \"justification\": \"Bien explicado.\"}";
  private static final OperationDeadline DEADLINE = () -> Duration.ofSeconds(9);

  @TestFactory
  List<DynamicTest> theOpenAnswerGraderServesWhatTheCurrentCodeServes() {
    var tests = new ArrayList<DynamicTest>();
    for (boolean ownModel : new boolean[] {true, false}) {
      for (Case scenario : PolicyTruthTable.cases()) {
        String name = ownModel ? "OPEN_ANSWER_GRADER propio" : "OPEN_ANSWER_GRADER vía EVALUATOR";
        tests.add(DynamicTest.dynamicTest(name + " | " + scenario, () -> check(ownModel, scenario)));
      }
    }
    return tests;
  }

  private void check(boolean ownModel, Case scenario) {
    var served = new AtomicReference<String>();
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "OpenRouter", PolicyTruthTable.ORG_MODEL, "1", "enabled");
    var configs = mock(FunctionModelConfigRepository.class);
    var config = Optional.of(new FunctionModelConfigRepository.Config(org.id(), scenario.enabled()));
    when(configs.find(ModelFunction.OPEN_ANSWER_GRADER, COURSE)).thenReturn(ownModel ? config : Optional.empty());
    when(configs.find(ModelFunction.EVALUATOR, COURSE)).thenReturn(ownModel ? Optional.empty() : config);
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var port = new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        served.set(invocation.modelId());
        return new ModelInvocationResult(VERDICT, "fake", invocation.modelId(), 10, 5);
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "x-ai/grok";
      }
    };
    var judge = new GatewayOpenAnswerJudge(configs, deployments, port, GatewayExecutor.disabled(), new ObjectMapper(),
        Duration.ofSeconds(2));
    PersonalKeyUse use = ownModel ? PersonalKeyUse.OPEN_ANSWER_GRADER : PersonalKeyUse.EVALUATOR;
    judge.setPersonalKeys(PolicyTruthTable.routing(scenario.key(), use, COURSE));

    Served actual;
    try {
      AiCallScope.with(new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, COURSE, UUID.randomUUID()),
          () -> judge.evaluate("¿Qué es X?", null, List.of(), "es una cosa", DEADLINE));
      actual = PolicyTruthTable.PERSONAL_MODEL.equals(served.get()) ? Served.PERSONAL : Served.ORGANIZATION;
    } catch (RuntimeException refused) {
      assertThat(served.get()).isNull();
      actual = Served.REFUSED;
    }

    assertThat(actual).as(scenario.toString()).isEqualTo(scenario.expected(true));
  }

  /** Una falla de la key personal cae al modelo de la organización; un timeout no se reintenta con la del sistema. */
  @TestFactory
  List<DynamicTest> aFailingPersonalCallFollowsTheCurrentFallbackRules() {
    return List.of(
        DynamicTest.dynamicTest("OPEN_ANSWER_GRADER | error del proveedor",
            () -> assertThat(failing(new IllegalStateException("la key falló"))).isEqualTo(Served.ORGANIZATION)),
        DynamicTest.dynamicTest("OPEN_ANSWER_GRADER | timeout",
            () -> assertThat(failing(null)).isEqualTo(Served.REFUSED)));
  }

  private Served failing(RuntimeException failure) {
    var served = new AtomicReference<String>();
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "OpenRouter", PolicyTruthTable.ORG_MODEL, "1", "enabled");
    var configs = mock(FunctionModelConfigRepository.class);
    when(configs.find(ModelFunction.OPEN_ANSWER_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(org.id(), true)));
    var deployments = mock(ModelDeploymentRepository.class);
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var port = new ModelInvocationPort() {
      @Override
      public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
        if (PolicyTruthTable.PERSONAL_MODEL.equals(invocation.modelId())) {
          if (failure == null) {
            // Timeout real: el proveedor tarda más que el plazo del intento.
            try {
              Thread.sleep(1500);
            } catch (InterruptedException interrupted) {
              Thread.currentThread().interrupt();
            }
            return new ModelInvocationResult(VERDICT, "fake", invocation.modelId(), 10, 5);
          }
          throw failure;
        }
        served.set(invocation.modelId());
        return new ModelInvocationResult(VERDICT, "fake", invocation.modelId(), 10, 5);
      }

      @Override
      public String provider() {
        return "fake";
      }

      @Override
      public String model() {
        return "x-ai/grok";
      }
    };
    var judge = new GatewayOpenAnswerJudge(configs, deployments, port, GatewayExecutor.disabled(), new ObjectMapper(),
        Duration.ofMillis(150));
    judge.setPersonalKeys(PolicyTruthTable.routing(PolicyTruthTable.Key.PRESENT, PersonalKeyUse.OPEN_ANSWER_GRADER, COURSE));
    try {
      AiCallScope.with(new AiCallAttribution(AiCallDomain.OPEN_ANSWER_GRADER, COURSE, UUID.randomUUID()),
          () -> judge.evaluate("¿Qué es X?", null, List.of(), "es una cosa", DEADLINE));
    } catch (RuntimeException refused) {
      assertThat(served.get()).isNull();
      return Served.REFUSED;
    }
    return Served.ORGANIZATION;
  }
}
