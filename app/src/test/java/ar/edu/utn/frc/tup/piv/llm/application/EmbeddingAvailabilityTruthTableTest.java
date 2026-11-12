package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Case;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.Key;
import ar.edu.utn.frc.tup.piv.llm.application.service.PolicyTruthTable.CourseOverride;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.mockito.Answers;

/** Tabla de verdad de hoy del EMBEDDING: no usa key personal (no es un {@code PersonalKeyUse}); solo manda
 * {@code enabled} de la función, con el override del curso por encima de la global. */
class EmbeddingAvailabilityTruthTableTest {
  private static final UUID COURSE = UUID.randomUUID();

  @TestFactory
  List<DynamicTest> embeddingFollowsOnlyTheEnabledFlag() {
    var tests = new ArrayList<DynamicTest>();
    for (Case scenario : PolicyTruthTable.cases()) {
      if (scenario.key() == Key.ABSENT) {
        tests.add(DynamicTest.dynamicTest("EMBEDDING | " + scenario, () -> check(scenario)));
      }
    }
    return tests;
  }

  private void check(Case scenario) {
    var deployments = mock(ModelDeploymentRepository.class);
    var org = new ModelDeploymentSummary(UUID.randomUUID(), "fake", "fake-embedding-768", "1", "ENABLED");
    when(deployments.byId(org.id())).thenReturn(Optional.of(org));
    var configs = mock(FunctionModelAssignmentPort.class);
    var global = new FunctionModelConfiguration(org.id(), scenario.globalEnabled());
    when(configs.findConfiguration(ModelFunction.EMBEDDING)).thenReturn(Optional.of(global));
    when(configs.findConfiguration(ModelFunction.EMBEDDING, COURSE)).thenReturn(Optional.of(
        scenario.override() == CourseOverride.NONE ? global
            : new FunctionModelConfiguration(org.id(), scenario.override() == CourseOverride.ENABLED)));
    var adapter = mock(EmbeddingPort.class, Answers.CALLS_REAL_METHODS);
    when(adapter.embed(any())).thenReturn(new EmbeddingResult(new float[768], "fake", "fake-embedding-768"));
    var service = new EmbeddingInvocationService(configs, deployments, adapter);

    boolean served;
    try {
      AiCallScope.with(new AiCallAttribution(AiCallDomain.RAG, COURSE, UUID.randomUUID()),
          () -> service.embed("hola", Duration.ofSeconds(1)));
      served = true;
    } catch (IllegalStateException refused) {
      served = false;
    }

    assertThat(served).as(scenario.toString()).isEqualTo(scenario.enabled());
  }
}
